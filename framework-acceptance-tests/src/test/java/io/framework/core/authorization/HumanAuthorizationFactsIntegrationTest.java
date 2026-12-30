package io.framework.core.authorization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.authorization.role.AuthRoleService;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.testing.HumanLoginRequests;
import io.framework.testing.PostgresTestDatabase;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Real persisted-role and Gate regression; no production role or credentials are modified. */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@Import(TestAppManifestResolverConfiguration.class)
@AutoConfigureMockMvc
class HumanAuthorizationFactsIntegrationTest {
    private static final String TEST_PASSWORD = "test-only-strong-password";
    private static final String ROOT_IDENTIFIER = "facts-root@example.test";

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("human_authorization_facts");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add(
                "framework.auth.service-token-signing-secret",
                () -> "test-facts-signing-secret-at-least-32-bytes");
        registry.add(
                "framework.auth.gate-audience-uri", () -> "https://framework.example.test/gate");
        // Real one-shot bootstrap in this isolated database; no forged administrator relation.
        registry.add("framework.auth.initial-administrator.enabled", () -> "true");
        registry.add("framework.auth.initial-administrator.display-name", () -> "Facts test root");
        registry.add("framework.auth.initial-administrator.identifier", () -> ROOT_IDENTIFIER);
        registry.add("framework.auth.initial-administrator.password", () -> TEST_PASSWORD);
    }

    @Autowired HumanIdentityService humans;
    @Autowired NodeService nodes;
    @Autowired AuthRoleService roles;
    @Autowired MockMvc http;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    @Test
    void ordinaryCallerReadsOnlyOwnRolesWithoutGainingAdministrativeActions() throws Exception {
        Principal admin = administrator();
        Principal alice = login();
        Principal bob = login();
        UUID aliceRole = roles.createRole("Alice role " + UUID.randomUUID(), null, context(admin));
        UUID bobRole = roles.createRole("Bob role " + UUID.randomUUID(), null, context(admin));
        roles.assignRole(alice.id(), aliceRole, context(admin), null);
        roles.assignRole(bob.id(), bobRole, context(admin), null);

        JsonNode facts = facts(alice);
        assertThat(facts.size()).isEqualTo(3);
        assertThat(facts.path("humanNodeId").asText()).isEqualTo(alice.id().toString());
        assertThat(facts.path("platformAdministrator").asBoolean()).isFalse();
        assertThat(facts.path("roleIds"))
                .isEqualTo(mapper.valueToTree(List.of(aliceRole.toString())));
        assertThat(facts(admin).path("platformAdministrator").asBoolean()).isTrue();
        http.perform(
                        post("/gate/invoke")
                                .header("X-Human-Authorization", "Bearer " + alice.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"action\":\"auth.role.create\",\"input\":{\"name\":\"Forbidden role\"}}"))
                .andExpect(status().isForbidden());
        http.perform(
                        post("/gate/invoke")
                                .header("X-Human-Authorization", "Bearer " + alice.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        mapper.writeValueAsString(
                                                Map.of(
                                                        "action",
                                                        HumanAuthorizationContextActions.ACTION,
                                                        "input",
                                                        Map.of("humanNodeId", bob.id())))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void membershipExpiryRevocationAndRoleLifecycleAreReadAgain() throws Exception {
        Principal admin = administrator();
        Principal subject = login();
        UUID role = roles.createRole("Lifecycle role " + UUID.randomUUID(), null, context(admin));
        var membership =
                roles.assignRole(
                        subject.id(), role, context(admin), OffsetDateTime.now().plusHours(1));
        assertThat(facts(subject).path("roleIds").size()).isEqualTo(1);
        roles.revokeMembership(membership.id(), membership.revision(), context(admin));
        assertThat(facts(subject).path("roleIds").size()).isZero();

        UUID expiringRole =
                roles.createRole("Expired role " + UUID.randomUUID(), null, context(admin));
        var expiring =
                roles.assignRole(
                        subject.id(),
                        expiringRole,
                        context(admin),
                        OffsetDateTime.now().plusHours(1));
        jdbc.update(
                "UPDATE fw_node_relation SET valid_from=CURRENT_TIMESTAMP-INTERVAL '2 hours',valid_until=CURRENT_TIMESTAMP-INTERVAL '1 hour' WHERE id=?",
                expiring.id());
        assertThat(facts(subject).path("roleIds").size()).isZero();

        UUID inactiveRole =
                roles.createRole("Inactive role " + UUID.randomUUID(), null, context(admin));
        roles.assignRole(subject.id(), inactiveRole, context(admin), null);
        NodeDtos.NodeView current = nodes.get(inactiveRole);
        nodes.archive(inactiveRole, current.revision());
        assertThat(facts(subject).path("roleIds").size()).isZero();
    }

    @Test
    void missingExpiredAndLoggedOutHumanSessionsAreRejected() throws Exception {
        http.perform(
                        post("/gate/invoke")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(request()))
                .andExpect(status().isUnauthorized());
        Principal expired = login();
        jdbc.update(
                "UPDATE fw_auth_human_session SET expires_at=CURRENT_TIMESTAMP-INTERVAL '1 second' WHERE id=?",
                expired.sessionId());
        http.perform(
                        post("/gate/invoke")
                                .header("X-Human-Authorization", "Bearer " + expired.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(request()))
                .andExpect(status().isUnauthorized());
        Principal loggedOut = login();
        http.perform(
                        post("/auth/human/logout")
                                .header("Authorization", "Bearer " + loggedOut.token()))
                .andExpect(status().isOk());
        http.perform(
                        post("/gate/invoke")
                                .header("X-Human-Authorization", "Bearer " + loggedOut.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(request()))
                .andExpect(status().isUnauthorized());
    }

    private Principal login() throws Exception {
        String identifier = "facts-" + UUID.randomUUID() + "@example.test";
        humans.create("Facts human", identifier, TEST_PASSWORD);
        return loginIdentifier(identifier);
    }

    private Principal loginIdentifier(String identifier) throws Exception {
        JsonNode token =
                mapper.readTree(
                        http.perform(
                                        post("/auth/human/login")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        HumanLoginRequests.withCaptcha(
                                                                jdbc,
                                                                mapper.writeValueAsString(
                                                                        Map.of(
                                                                                "identifier",
                                                                                identifier,
                                                                                "password",
                                                                                TEST_PASSWORD)))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String accessToken = token.path("accessToken").asText();
        JsonNode session =
                mapper.readTree(
                        http.perform(
                                        get("/auth/human/session")
                                                .header("Authorization", "Bearer " + accessToken))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        return new Principal(
                UUID.fromString(session.path("humanNodeId").asText()),
                accessToken,
                UUID.fromString(token.path("sessionId").asText()));
    }

    private Principal administrator() throws Exception {
        return loginIdentifier(ROOT_IDENTIFIER);
    }

    private AuthenticatedContext context(Principal principal) {
        return new AuthenticatedContext(null, null, principal.id(), Map.of());
    }

    private String request() throws Exception {
        return mapper.writeValueAsString(
                Map.of("action", HumanAuthorizationContextActions.ACTION, "input", Map.of()));
    }

    private JsonNode facts(Principal principal) throws Exception {
        return mapper.readTree(
                http.perform(
                                post("/gate/invoke")
                                        .header(
                                                "X-Human-Authorization",
                                                "Bearer " + principal.token())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(request()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
    }

    private record Principal(UUID id, String token, UUID sessionId) {}
}
