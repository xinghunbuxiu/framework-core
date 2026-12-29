package io.framework.core.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.node.PlatformBootstrap;
import io.framework.testing.HumanLoginRequests;
import io.framework.testing.PostgresTestDatabase;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
        classes = FrameworkCoreApplication.class,
        properties = "framework.cors.allowed-origins=https://console.example.test")
@AutoConfigureMockMvc
class CoreManagementGateIntegrationTest {

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_core_management");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add(
                "framework.auth.service-token-signing-secret",
                () -> "test-only-signing-secret-at-least-32-bytes-long");
        registry.add(
                "framework.auth.gate-audience-uri", () -> "https://framework.example.test/gate");
    }

    @Autowired PlatformBootstrap bootstrap;

    @Autowired HumanIdentityService humans;

    @Autowired GateRegistry gate;

    @Autowired MockMvc mockMvc;

    @Autowired ObjectMapper mapper;

    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void resetPlatform() {
        jdbc.update("DELETE FROM fw_auth_oauth_grant_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_session_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_refresh_token_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_refresh_token");
        jdbc.update("DELETE FROM fw_auth_human_session");
        jdbc.update("DELETE FROM fw_auth_human_credential_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_credential");
        jdbc.update("DELETE FROM fw_auth_service_credential_audit_event");
        jdbc.update("DELETE FROM fw_auth_client_credential");
        jdbc.update("DELETE FROM fw_authz_decision_event");
        jdbc.update("DELETE FROM fw_app_action_request_review");
        jdbc.update("DELETE FROM fw_node_relation_audit_event");
        jdbc.update("DELETE FROM fw_node_relation");
        jdbc.update("DELETE FROM fw_platform_role_catalog_entry");
        jdbc.update(
                "DELETE FROM fw_node_attr WHERE node_id <> ?", PlatformBootstrap.PLATFORM_NODE_ID);
        jdbc.update("DELETE FROM fw_node WHERE id <> ?", PlatformBootstrap.PLATFORM_NODE_ID);
        jdbc.update("DELETE FROM fw_node_type WHERE id <> ?", PlatformBootstrap.PLATFORM_TYPE_ID);
        bootstrap.initialize();
    }

    @Test
    void corsAllowsOnlyTheExplicitIntegrationConsoleOrigin() throws Exception {
        mockMvc.perform(
                        options("/gate/catalog")
                                .header("Origin", "https://console.example.test")
                                .header("Access-Control-Request-Method", "GET")
                                .header("Access-Control-Request-Headers", "authorization"))
                .andExpect(status().isOk())
                .andExpect(
                        header().string(
                                        "Access-Control-Allow-Origin",
                                        "https://console.example.test"));
        mockMvc.perform(
                        options("/gate/catalog")
                                .header("Origin", "https://untrusted.example.test")
                                .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden());
    }

    @Test
    void directNodeManagementRoutesAreNotPublished() throws Exception {
        mockMvc.perform(get("/api/core/nodes")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/core/node-types")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/core/nodes/{id}/attributes", UUID.randomUUID()))
                .andExpect(status().isNotFound());
        mockMvc.perform(
                        post("/api/core/nodes")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(
                        post("/api/core/node-types")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void coreRegistryActionsRequirePlatformAdministratorMembershipAndAreAudited() throws Exception {
        assertThat(gate.find("core.node.list")).isNotNull();
        assertThat(gate.find("core.node.list").nodeId())
                .isEqualTo(PlatformBootstrap.PLATFORM_NODE_ID);
        String identifier = "core-admin-" + UUID.randomUUID() + "@example.test";
        var administrator =
                humans.create("Core Platform Administrator", identifier, "a-strong-password-123");
        JsonNode adminLogin =
                mapper.readTree(
                        mockMvc.perform(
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
                                                                                "a-strong-password-123")))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String token = adminLogin.path("accessToken").asText();
        assertThat(token).isNotBlank();
        var denied =
                mockMvc.perform(
                                post("/gate/invoke")
                                        .header("X-Human-Authorization", "Bearer " + token)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
            {"action":"core.node.list","input":{"page":0,"size":20}}
            """))
                        .andExpect(status().isForbidden())
                        .andReturn();
        UUID deniedCorrelation =
                UUID.fromString(denied.getResponse().getHeader("X-Correlation-ID"));
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_authz_decision_event
            WHERE correlation_id=? AND target_node_id=? AND action_id=?
              AND human_node_id=? AND decision='DENY'
            """,
                                Integer.class,
                                deniedCorrelation,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "core.node.list",
                                administrator.humanIdentityNodeId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_runtime_event
            WHERE correlation_id=? AND event_type='SECURITY_DECISION'
              AND outcome='REJECTED' AND reason_code='AUTHORIZATION_REJECTED'
              AND human_node_id=?
            """,
                                Integer.class,
                                deniedCorrelation,
                                administrator.humanIdentityNodeId()))
                .isEqualTo(1);
        insertAdministratorMembership(administrator.humanIdentityNodeId());
        String response =
                mockMvc.perform(
                                post("/gate/invoke")
                                        .header("X-Human-Authorization", "Bearer " + token)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
            {"action":"core.node.list","input":{"page":0,"size":20}}
            """))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode result = mapper.readTree(response);
        assertThat(result.path("items").isArray()).isTrue();
        assertThat(result.path("page").asInt()).isZero();
        var typeResponse =
                mockMvc.perform(
                                post("/gate/invoke")
                                        .header("X-Human-Authorization", "Bearer " + token)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
            {"action":"core.node-type.create","input":{
              "namespace":"APP.test",
              "code":"SECURE_RESOURCE",
              "name":"Secure Resource",
              "attributesSchema":{"type":"object","additionalProperties":false},
              "relationRules":{"schemaVersion":2,"outgoing":[]},
              "lifecycleRules":{},
              "parentRules":{}
            }}
            """))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode type = mapper.readTree(typeResponse);
        assertThat(type.path("namespace").asText()).isEqualTo("APP.test");
        assertThat(type.path("registeredByNodeId").asText())
                .isEqualTo(PlatformBootstrap.PLATFORM_NODE_ID.toString());
        UUID allowCorrelation =
                UUID.fromString(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header("X-Human-Authorization", "Bearer " + token)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        """
            {"action":"core.node.list","input":{"page":0,"size":20}}
            """))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getHeader("X-Correlation-ID"));
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_authz_decision_event
            WHERE correlation_id=? AND target_node_id=? AND action_id=?
              AND human_node_id=? AND decision='ALLOW'
            """,
                                Integer.class,
                                allowCorrelation,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "core.node.list",
                                administrator.humanIdentityNodeId()))
                .isEqualTo(1);
        assertThat(gate.find("core.runtime-event.list")).isNotNull();
        JsonNode runtimeEvents =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header("X-Human-Authorization", "Bearer " + token)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        mapper.writeValueAsString(
                                                                Map.of(
                                                                        "action",
                                                                        "core.runtime-event.list",
                                                                        "input",
                                                                        Map.of(
                                                                                "correlationId",
                                                                                allowCorrelation
                                                                                        .toString(),
                                                                                "page",
                                                                                0,
                                                                                "size",
                                                                                20)))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(runtimeEvents.path("items").isArray()).isTrue();
        assertThat(runtimeEvents.path("items").toString()).contains("SECURITY_DECISION");
        assertThat(runtimeEvents.path("items").toString()).contains("GATE_INVOCATION");
        assertThat(runtimeEvents.path("total").asLong()).isGreaterThanOrEqualTo(2);
        assertThat(gate.find("core.database.diagnostics")).isNotNull();
        JsonNode diagnostics =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header("X-Human-Authorization", "Bearer " + token)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        mapper.writeValueAsString(
                                                                Map.of(
                                                                        "action",
                                                                        "core.database.diagnostics",
                                                                        "input",
                                                                        Map.of()))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(diagnostics.path("connection").path("connected").asBoolean()).isTrue();
        assertThat(diagnostics.path("connection").path("databaseProduct").asText())
                .containsIgnoringCase("PostgreSQL");
        assertThat(diagnostics.path("migrations").path("latestSuccessfulVersion").asText())
                .isNotBlank();
        assertThat(diagnostics.path("tables").toString()).contains("fw_node", "fw_runtime_event");
        assertThat(diagnostics.path("rowCounts").toString()).contains("fw_node");
        // Table names may include "secret" (fw_secret_*); assert against credential material, not
        // substring.
        assertThat(diagnostics.toString())
                .doesNotContain("password_hash", "a-strong-password", "accessToken");
        assertThat(diagnostics.toString())
                .doesNotContain("\"secretValue\"", "\"clientSecret\"", "\"password\"");
    }

    private void insertAdministratorMembership(UUID humanNodeId) {
        String uniquenessKey =
                """
            {"mode":"GLOBAL","sourceNodeTypeId":"%s","relationType":"AUTH.MEMBER_OF",
             "sourceNodeId":"%s","targetNodeId":"%s"}
            """
                        .formatted(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                humanNodeId,
                                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        jdbc.update(
                """
            INSERT INTO fw_node_relation
              (id,source_node_id,source_node_type_id,relation_type,target_node_id,
               declared_by_node_id,status,uniqueness_key,attributes,allow_self,
               valid_from,valid_until,revision,created_at,updated_at)
            VALUES (?,?,?,'AUTH.MEMBER_OF',?,?,'ACTIVE',?::jsonb,'{}'::jsonb,false,
                    CURRENT_TIMESTAMP,NULL,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """,
                UUID.randomUUID(),
                humanNodeId,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                PlatformBootstrap.PLATFORM_NODE_ID,
                uniquenessKey);
    }
}
