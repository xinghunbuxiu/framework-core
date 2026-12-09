package io.framework.core.node;

import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.auth.ServiceCredentialService;
import io.framework.core.auth.ServiceTokenService;
import io.framework.core.gate.GateRegistry;
import io.framework.core.gate.GateInvocationController;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(classes = FrameworkCoreApplication.class)
@AutoConfigureMockMvc
class ServiceCredentialPostgresTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("framework_auth").withUsername("framework").withPassword("framework");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("framework.auth.service-token-signing-secret", () -> "test-only-signing-secret-at-least-32-bytes-long");
    }

    @Autowired NodeService nodes;
    @Autowired NodeRelationService relations;
    @Autowired PlatformBootstrap bootstrap;
    @Autowired ServiceCredentialService credentials;
    @Autowired ServiceTokenService tokens;
    @Autowired GateRegistry gateRegistry;
    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper objectMapper;

    UUID appId;
    UUID instanceId;
    UUID identityId;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        appId = activeNode(PlatformBootstrap.APP_TYPE_ID, "Auth test APP");
        instanceId = activeNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Auth test Instance");
        identityId = activeNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Auth test SERVICE Identity");

        relations.createSystem(new NodeRelationDtos.CreateRequest(
            appId, "SYS.APP_SERVICE_IDENTITY", identityId,
            PlatformBootstrap.PLATFORM_NODE_ID, null, null, objectMapper.createObjectNode()));
        relations.createSystem(new NodeRelationDtos.CreateRequest(
            instanceId, "SYS.INSTANCE_OF_APP", appId,
            PlatformBootstrap.PLATFORM_NODE_ID, null, null, objectMapper.createObjectNode()));
        relations.createSystem(new NodeRelationDtos.CreateRequest(
            instanceId, "SYS.INSTANCE_USES_IDENTITY", identityId,
            PlatformBootstrap.PLATFORM_NODE_ID, null, null, objectMapper.createObjectNode()));
    }

    @Test
    void serviceCredentialLifecycleAuthenticatesRotatesAndRevokes() {
        var issued = credentials.create(instanceId, identityId, OffsetDateTime.now().plusHours(1));
        assertThat(issued.clientId()).startsWith("fwc_");
        assertThat(issued.clientSecret()).startsWith("fws_");
        assertThat(jdbc.queryForObject(
            "SELECT secret_hash FROM fw_auth_client_credential WHERE id=?",
            String.class, issued.id())).isNotEqualTo(issued.clientSecret());

        var principal = credentials.authenticate(issued.clientId(), issued.clientSecret());
        assertThat(principal.appNodeId()).isEqualTo(appId);
        assertThat(principal.instanceNodeId()).isEqualTo(instanceId);
        assertThat(principal.identityNodeId()).isEqualTo(identityId);

        assertThatThrownBy(() -> credentials.authenticate(issued.clientId(), "wrong-secret"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        var suspended = credentials.suspend(issued.id(), issued.revision());
        assertThat(suspended.status()).isEqualTo("SUSPENDED");
        assertThatThrownBy(() -> credentials.authenticate(issued.clientId(), issued.clientSecret()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        var resumed = credentials.resume(issued.id(), suspended.revision());
        assertThat(resumed.status()).isEqualTo("ACTIVE");

        var rotated = credentials.rotate(issued.id(), resumed.revision());
        assertThat(rotated.id()).isNotEqualTo(issued.id());
        assertThat(credentials.get(issued.id()).status()).isEqualTo("REVOKED");
        assertThatThrownBy(() -> credentials.authenticate(issued.clientId(), issued.clientSecret()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(credentials.authenticate(rotated.clientId(), rotated.clientSecret()).appNodeId())
            .isEqualTo(appId);

        var revoked = credentials.revoke(rotated.id(), rotated.revision());
        assertThat(revoked.status()).isEqualTo("REVOKED");
        assertThatThrownBy(() -> credentials.authenticate(rotated.clientId(), rotated.clientSecret()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void credentialCannotAuthenticateWhenSystemRelationChainIsBroken() {
        var issued = credentials.create(instanceId, identityId, null);
        var identityRelation = relations.list(instanceId, identityId,
            "SYS.INSTANCE_USES_IDENTITY", "ACTIVE", 0, 10).items().get(0);
        relations.revoke(identityRelation.id(), identityRelation.revision());

        assertThatThrownBy(() -> credentials.authenticate(issued.clientId(), issued.clientSecret()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void expiredCredentialIsReleasedBeforeIssuingReplacement() {
        var issued = credentials.create(instanceId, identityId, OffsetDateTime.now().plusHours(1));
        jdbc.update("""
            UPDATE fw_auth_client_credential
            SET expires_at=CURRENT_TIMESTAMP - INTERVAL '1 second'
            WHERE id=?
            """, issued.id());

        assertThatThrownBy(() -> credentials.authenticate(issued.clientId(), issued.clientSecret()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        var replacement = credentials.create(instanceId, identityId, null);
        assertThat(replacement.id()).isNotEqualTo(issued.id());
        assertThat(credentials.get(issued.id()).status()).isEqualTo("EXPIRED");
    }


    @Test
    void expiredCredentialCannotRotateAndScheduledExpiryOwnsStateTransition() {
        var issued = credentials.create(instanceId, identityId, OffsetDateTime.now().plusHours(1));
        jdbc.update("""
            UPDATE fw_auth_client_credential
            SET expires_at=CURRENT_TIMESTAMP - INTERVAL '1 second'
            WHERE id=?
            """, issued.id());

        assertThatThrownBy(() -> credentials.rotate(issued.id(), issued.revision()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        // The failed rotate transaction must not attempt an update and then roll it back.
        // Expiration state is maintained by the dedicated scheduled cleanup operation.
        assertThat(credentials.get(issued.id()).status()).isEqualTo("ACTIVE");
        assertThat(credentials.expireDue()).isEqualTo(1);
        assertThat(credentials.get(issued.id()).status()).isEqualTo("EXPIRED");
    }


    @Test
    void serviceAccessTokenIsSignedAndOnlineRevocationIsImmediate() {
        var issued = credentials.create(instanceId, identityId, OffsetDateTime.now().plusHours(1));
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        assertThat(access.tokenType()).isEqualTo("Bearer");
        assertThat(access.expiresIn()).isEqualTo(300);
        var context = tokens.validate(access.accessToken());
        assertThat(context.serviceNodeId()).isEqualTo(identityId);
        assertThat(context.attributes()).containsEntry("appNodeId", appId.toString());

        String tampered = access.accessToken().substring(0, access.accessToken().length() - 1) + "x";
        assertThatThrownBy(() -> tokens.validate(tampered))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        credentials.revoke(issued.id(), issued.revision());
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void serviceAccessTokenIsInvalidatedWhenCredentialIsSuspended() {
        var issued = credentials.create(instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        credentials.suspend(issued.id(), issued.revision());
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }


    @Test
    void serviceAccessTokenIsInvalidatedWhenSystemRelationIsRevoked() {
        var issued = credentials.create(instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        var relation = relations.list(instanceId, identityId,
            "SYS.INSTANCE_USES_IDENTITY", "ACTIVE", 0, 10).items().get(0);
        relations.revoke(relation.id(), relation.revision());
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void serviceAccessTokenIsInvalidatedWhenPrincipalRevisionChanges() {
        var issued = credentials.create(instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        jdbc.update("UPDATE fw_node SET revision=revision+1 WHERE id=?", appId);
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }


    @Test
    void serviceTokenIsInvalidatedWhenInstanceOwnerBecomesInactive() {
        UUID ownerId = activeNode(PlatformBootstrap.APP_TYPE_ID, "Alternate Owner");
        jdbc.update("UPDATE fw_node SET owner_node_id=? WHERE id=?", ownerId, instanceId);
        var issued = credentials.create(instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());

        jdbc.update("UPDATE fw_node SET status='DISABLED',revision=revision+1 WHERE id=?", ownerId);
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void serviceTokenIsInvalidatedWhenInstanceParentBecomesInactive() {
        UUID parentId = activeNode(PlatformBootstrap.APP_TYPE_ID, "Alternate Parent");
        jdbc.update("UPDATE fw_node SET parent_node_id=? WHERE id=?", parentId, instanceId);
        var issued = credentials.create(instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());

        jdbc.update("UPDATE fw_node SET status='DISABLED',revision=revision+1 WHERE id=?", parentId);
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }


    @Test
    void httpGateAuthenticatesBearerAndDispatchesToRegisteredNode() throws Exception {
        var issued = credentials.create(instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        String action = "test.service.echo";
        var inputSchema = objectMapper.readTree("""
            {"type":"object","additionalProperties":false,
             "properties":{"payload":{"type":"string"}},"required":["payload"]}
            """);
        var outputSchema = objectMapper.readTree("""
            {"type":"object","additionalProperties":false,
             "properties":{"serviceIdentity":{"type":"string"}},"required":["serviceIdentity"]}
            """);
        var entry = new NodeManifest.Entry(action, NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.NOT_REQUIRED,
            NodeManifest.Requirement.NOT_REQUIRED, inputSchema, outputSchema);
        gateRegistry.register(new NodeManifest("1", identityId, "SYS.SERVICE_IDENTITY",
            java.util.List.of(entry)), java.util.Map.of(action,
                (input, context) -> objectMapper.createObjectNode()
                    .put("serviceIdentity", context.serviceNodeId().toString())));
        try {
            mockMvc.perform(post("/gate/invoke")
                    .header("Authorization", "Bearer " + access.accessToken())
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .content("""
                        {"action":"test.service.echo","input":{"payload":"hello"}}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serviceIdentity").value(identityId.toString()));

            mockMvc.perform(post("/gate/invoke")
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(java.util.Map.of("action", action, "input", java.util.Map.of("payload", "hello")))))
                .andExpect(status().isUnauthorized());
        } finally {
            gateRegistry.unregister(identityId);
        }
    }

    private UUID activeNode(UUID typeId, String name) {
        var created = nodes.create(new NodeDtos.CreateRequest(typeId,
            PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_NODE_ID, name, null));
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", created.id());
        return created.id();
    }
}
