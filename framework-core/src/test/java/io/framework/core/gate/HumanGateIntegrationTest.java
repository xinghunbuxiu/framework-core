package io.framework.core.gate;

import io.framework.api.node.NodeManifest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.auth.HumanIdentityService;
import io.framework.core.auth.ServiceCredentialService;
import io.framework.core.auth.FrameworkActionAuthorization;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.NodeRelationService;
import io.framework.core.node.NodeRelationTestFixtures;
import io.framework.core.node.NodeTypeDtos;
import io.framework.core.node.NodeTypeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest(classes = FrameworkCoreApplication.class)
@AutoConfigureMockMvc
class HumanGateIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("framework_human_gate").withUsername("framework").withPassword("framework");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("framework.auth.service-token-signing-secret",
            () -> "test-only-signing-secret-at-least-32-bytes-long");
    }

    @Autowired PlatformBootstrap bootstrap;
    @Autowired NodeService nodes;
    @Autowired NodeTypeService nodeTypes;
    @Autowired HumanIdentityService humans;
    @Autowired ServiceCredentialService serviceCredentials;
    @Autowired NodeRelationService nodeRelations;
    @Autowired FrameworkActionAuthorization actionAuthorization;
    @Autowired GateRegistry gateRegistry;
    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    private UUID businessNodeId;
    private long businessNodeRevision;
    private static final String ACTION = "test.human.profile";

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM fw_auth_human_refresh_token");
        jdbc.update("DELETE FROM fw_auth_human_session");
        jdbc.update("DELETE FROM fw_auth_human_credential");
        jdbc.update("DELETE FROM fw_authz_decision_event");
        jdbc.update("DELETE FROM fw_node_relation_audit_event");
        jdbc.update("DELETE FROM fw_node_relation");
        jdbc.update("DELETE FROM fw_node_attr WHERE node_id NOT IN (?,?)",
            PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        jdbc.update("DELETE FROM fw_node WHERE id NOT IN (?,?)",
            PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        jdbc.update("DELETE FROM fw_node_type WHERE id NOT IN (?,?,?,?,?,?)",
            PlatformBootstrap.PLATFORM_TYPE_ID, PlatformBootstrap.APP_TYPE_ID,
            PlatformBootstrap.APP_INSTANCE_TYPE_ID, PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
            PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID, PlatformBootstrap.AUTH_ROLE_TYPE_ID);
        bootstrap.initialize();
        var type = nodeTypes.create(new NodeTypeDtos.CreateRequest("APP.test", "BUSINESS_PROFILE",
            "Business Profile", PlatformBootstrap.PLATFORM_NODE_ID, null, null, null, null, null));
        var businessNode = nodes.create(new NodeDtos.CreateRequest(type.id(),
            PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_NODE_ID, "Business Profile", null));
        businessNodeId = businessNode.id();
        gateRegistry.unregister(businessNodeId);
        businessNodeRevision = businessNode.revision();
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", businessNodeId);
    }

    @Test
    void humanActionAuthorizationRequiresEffectiveMembershipAndExactRoleGrant() throws Exception {
        var identity = humans.create("Authorized Human", "authorized-human@example.com", "a-strong-password-123");
        var role = nodes.create(new NodeDtos.CreateRequest(PlatformBootstrap.AUTH_ROLE_TYPE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_NODE_ID, "Profile Reader", null));
        jdbc.update("""
            UPDATE fw_node SET status='ACTIVE',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND type_id=? AND status='PENDING'
            """, role.id(), PlatformBootstrap.AUTH_ROLE_TYPE_ID);

        JsonNode schema = mapper.readTree("{\"type\":\"object\"}");
        NodeManifest.Entry entry = new NodeManifest.Entry(ACTION, NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
            NodeManifest.Requirement.REQUIRED, schema, schema);
        gateRegistry.register(new NodeManifest("1", businessNodeId, "APP.BUSINESS_PROFILE", List.of(entry)),
            Map.of(ACTION, (input, context) -> mapper.createObjectNode()));
        var context = new AuthenticatedContext(null, null, identity.humanIdentityNodeId(), Map.of());

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            actionAuthorization.authorize(businessNodeId, ACTION, context, false, true))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        insertAuthorizationRelation(identity.humanIdentityNodeId(), PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
            "AUTH.MEMBER_OF", role.id(), "{}");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            actionAuthorization.authorize(businessNodeId, ACTION, context, false, true))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        insertAuthorizationRelation(role.id(), PlatformBootstrap.AUTH_ROLE_TYPE_ID,
            "AUTH.GRANTS_ACTION", businessNodeId, mapper.writeValueAsString(
                mapper.createObjectNode().put("actionId", ACTION)));

        actionAuthorization.authorize(businessNodeId, ACTION, context, false, true);

        jdbc.update("""
            UPDATE fw_node_relation SET status='REVOKED',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE source_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
              AND target_node_id=? AND attributes->>'actionId'=?
            """, role.id(), businessNodeId, ACTION);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            actionAuthorization.authorize(businessNodeId, ACTION, context, false, true))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertAuditCounts(4, 1, 3);
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE target_node_id=? AND action_id=? AND human_node_id=?
              AND reason_code='HUMAN_ACTION_GRANT_MISSING'
            """, Integer.class, businessNodeId, ACTION, identity.humanIdentityNodeId())).isEqualTo(3);
        gateRegistry.unregister(businessNodeId);
    }

    @Test
    void appActionAuthorizationRequiresMatchingActiveApprovalRelation() throws Exception {
        var app = nodes.create(new NodeDtos.CreateRequest(PlatformBootstrap.APP_TYPE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_NODE_ID, "Profile Client App", null));
        jdbc.update("""
            UPDATE fw_node SET status='ACTIVE',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND type_id=? AND status='PENDING'
            """, app.id(), PlatformBootstrap.APP_TYPE_ID);

        var serviceIdentity = nodes.create(new NodeDtos.CreateRequest(
            PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, PlatformBootstrap.PLATFORM_NODE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID, "Profile Client Service Identity", null));
        jdbc.update("""
            UPDATE fw_node SET status='ACTIVE',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND type_id=? AND status='PENDING'
            """, serviceIdentity.id(), PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID);

        UUID requestId = UUID.randomUUID();
        var requestAttributes = mapper.createObjectNode()
            .put("actionId", ACTION)
            .put("manifestVersion", "1");
        insertAppRelation(requestId, app.id(), "APP.REQUESTS_ACTION", businessNodeId,
            app.id(), requestAttributes.toString());

        var context = new AuthenticatedContext("profile-client", serviceIdentity.id(), null,
            Map.of("appNodeId", app.id().toString()));
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            actionAuthorization.authorize(businessNodeId, ACTION, context, true, false))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        UUID grantId = UUID.randomUUID();
        var grantAttributes = mapper.createObjectNode()
            .put("actionId", ACTION)
            .put("requestRelationId", requestId.toString());
        insertAppRelation(grantId, app.id(), "APP.GRANTS_ACTION", businessNodeId,
            PlatformBootstrap.PLATFORM_NODE_ID, grantAttributes.toString());

        actionAuthorization.authorize(businessNodeId, ACTION, context, true, false);

        jdbc.update("""
            UPDATE fw_node_relation SET status='REVOKED',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=?
            """, requestId);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            actionAuthorization.authorize(businessNodeId, ACTION, context, true, false))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertAuditCounts(3, 1, 2);
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE target_node_id=? AND action_id=? AND app_node_id=?
              AND reason_code='APP_ACTION_GRANT_MISSING'
            """, Integer.class, businessNodeId, ACTION, app.id())).isEqualTo(2);
    }

    private void assertDeniedDecisionAudit(org.springframework.test.web.servlet.MvcResult result,
                                           String reasonCode, UUID humanNodeId, UUID appNodeId) {
        UUID correlationId = UUID.fromString(
            result.getResponse().getHeader("X-Correlation-ID"));
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE correlation_id=? AND target_node_id=? AND action_id=?
              AND human_node_id=? AND app_node_id=?
              AND decision='DENY' AND reason_code=?
            """, Integer.class, correlationId, businessNodeId, ACTION,
            humanNodeId, appNodeId, reasonCode)).isEqualTo(1);
    }

    private void assertAuditCounts(int total, int allowed, int denied) {
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE target_node_id=? AND action_id=?
            """, Integer.class, businessNodeId, ACTION)).isEqualTo(total);
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE target_node_id=? AND action_id=? AND decision='ALLOW'
            """, Integer.class, businessNodeId, ACTION)).isEqualTo(allowed);
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE target_node_id=? AND action_id=? AND decision='DENY'
            """, Integer.class, businessNodeId, ACTION)).isEqualTo(denied);
    }

    private void insertAppRelation(UUID id, UUID appNodeId, String relationType,
                                   UUID targetNodeId, UUID declaredByNodeId,
                                   String attributes) throws Exception {
        var key = mapper.createObjectNode()
            .put("mode", "GLOBAL")
            .put("sourceNodeTypeId", PlatformBootstrap.APP_TYPE_ID.toString())
            .put("relationType", relationType)
            .put("sourceNodeId", appNodeId.toString())
            .put("targetNodeId", targetNodeId.toString());
        JsonNode relationAttributes = mapper.readTree(attributes);
        JsonNode actionId = relationAttributes.get("actionId");
        if (actionId != null && actionId.isTextual()) key.set("actionId", actionId);
        jdbc.update("""
            INSERT INTO fw_node_relation
              (id,source_node_id,source_node_type_id,relation_type,target_node_id,
               declared_by_node_id,status,uniqueness_key,attributes,allow_self,
               valid_from,valid_until,revision,created_at,updated_at)
            VALUES (?,?,?,?,?,?,'ACTIVE',?::jsonb,?::jsonb,false,
                    CURRENT_TIMESTAMP,NULL,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, id, appNodeId, PlatformBootstrap.APP_TYPE_ID, relationType, targetNodeId,
            declaredByNodeId, mapper.writeValueAsString(key), attributes);
    }

    private void insertAuthorizationRelation(UUID sourceNodeId, UUID sourceNodeTypeId,
                                             String relationType, UUID targetNodeId,
                                             String attributes) {
        String uniquenessKey = """
            {"mode":"GLOBAL","sourceNodeTypeId":"%s","relationType":"%s",
             "sourceNodeId":"%s","targetNodeId":"%s"%s}
            """.formatted(sourceNodeTypeId, relationType, sourceNodeId, targetNodeId,
                "AUTH.GRANTS_ACTION".equals(relationType)
                    ? ",\"actionId\":\"" + ACTION + "\"" : "");
        jdbc.update("""
            INSERT INTO fw_node_relation
              (id,source_node_id,source_node_type_id,relation_type,target_node_id,
               declared_by_node_id,status,uniqueness_key,attributes,allow_self,
               valid_from,valid_until,revision,created_at,updated_at)
            VALUES (?,?,?,?,?,?,'ACTIVE',?::jsonb,?::jsonb,false,
                    CURRENT_TIMESTAMP,NULL,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, UUID.randomUUID(), sourceNodeId, sourceNodeTypeId, relationType, targetNodeId,
            PlatformBootstrap.PLATFORM_NODE_ID, uniquenessKey, attributes);
    }

    @Test
    void humanLoginTokenIsAuthenticatedByAuthAndDispatchedByGateToBusinessNode() throws Exception {
        var identity = humans.create("Gate Human", "gate-human@example.com", "a-strong-password-123");
        JsonNode login = mapper.readTree(mockMvc.perform(post("/auth/human/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"identifier":"gate-human@example.com","password":"a-strong-password-123"}
                    """))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());

        String accessToken = login.path("accessToken").asText();
        assertThat(accessToken).isNotBlank();
        assertThat(login.path("refreshToken").asText()).isNotBlank();

        JsonNode schema = mapper.readTree("""
            {"type":"object","additionalProperties":false,
             "properties":{"requestedBy":{"type":"string"}},
             "required":["requestedBy"]}
            """);
        JsonNode outputSchema = mapper.readTree("""
            {"type":"object","additionalProperties":false,
             "properties":{"businessNode":{"type":"string"},"humanIdentity":{"type":"string"}},
             "required":["businessNode","humanIdentity"]}
            """);
        NodeManifest.Entry entry = new NodeManifest.Entry(ACTION, NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
            NodeManifest.Requirement.NOT_REQUIRED, schema, outputSchema);
        gateRegistry.register(new NodeManifest("1", businessNodeId, "APP.BUSINESS_PROFILE", List.of(entry)),
            Map.of(ACTION, (input, context) -> mapper.createObjectNode()
                .put("businessNode", businessNodeId.toString())
                .put("humanIdentity", context.humanNodeId().toString())));

        try {
            mockMvc.perform(post("/gate/invoke")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"action":"test.human.profile","input":{"requestedBy":"human"}}
                        """))
                .andExpect(status().isUnauthorized());

            String response = mockMvc.perform(post("/gate/invoke")
                    .header("X-Human-Authorization", "Bearer " + accessToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"action":"test.human.profile","input":{"requestedBy":"human"}}
                        """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

            JsonNode output = mapper.readTree(response);
            assertThat(output.path("businessNode").asText()).isEqualTo(businessNodeId.toString());
            assertThat(output.path("humanIdentity").asText()).isEqualTo(identity.humanIdentityNodeId().toString());

            var archived = nodes.archive(businessNodeId, businessNodeRevision);
            assertThat(archived.status()).isEqualTo("ARCHIVED");
            assertThat(archived.archivedAt()).isNotNull();
            assertThat(gateRegistry.find(ACTION)).isNull();
        } finally {
            gateRegistry.unregister(businessNodeId);
        }
    }

    @Test
    void gateRequiresBothHumanAndServicePrincipalsAndBothExactGrants() throws Exception {
        var human = humans.create("Dual Principal Human", "dual-principal@example.com", "a-strong-password-123");
        var role = nodes.create(new NodeDtos.CreateRequest(PlatformBootstrap.AUTH_ROLE_TYPE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_NODE_ID, "Dual Principal Role", null));
        jdbc.update("""
            UPDATE fw_node SET status='ACTIVE',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND type_id=? AND status='PENDING'
            """, role.id(), PlatformBootstrap.AUTH_ROLE_TYPE_ID);
        insertAuthorizationRelation(human.humanIdentityNodeId(), PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
            "AUTH.MEMBER_OF", role.id(), "{}");

        var app = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Dual Principal App");
        var instance = createActiveNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Dual Principal Instance");
        var serviceIdentity = createActiveNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
            "Dual Principal Service Identity");
        NodeRelationTestFixtures.createSystem(nodeRelations, new io.framework.core.node.NodeRelationDtos.CreateRequest(
            app, "SYS.APP_SERVICE_IDENTITY", serviceIdentity,
            PlatformBootstrap.PLATFORM_NODE_ID, null, null, mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(nodeRelations, new io.framework.core.node.NodeRelationDtos.CreateRequest(
            instance, "SYS.INSTANCE_OF_APP", app,
            PlatformBootstrap.PLATFORM_NODE_ID, null, null, mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(nodeRelations, new io.framework.core.node.NodeRelationDtos.CreateRequest(
            instance, "SYS.INSTANCE_USES_IDENTITY", serviceIdentity,
            PlatformBootstrap.PLATFORM_NODE_ID, null, null, mapper.createObjectNode()));

        var credential = serviceCredentials.create(instance, serviceIdentity, null);
        JsonNode serviceLogin = mapper.readTree(mockMvc.perform(post("/auth/service/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                    "clientId", credential.clientId(), "clientSecret", credential.clientSecret()))))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        String serviceToken = serviceLogin.path("accessToken").asText();
        assertThat(serviceToken).isNotBlank();

        JsonNode humanLogin = mapper.readTree(mockMvc.perform(post("/auth/human/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"identifier":"dual-principal@example.com","password":"a-strong-password-123"}
                    """))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        String humanToken = humanLogin.path("accessToken").asText();
        assertThat(humanToken).isNotBlank();

        UUID requestId = UUID.randomUUID();
        insertAppRelation(requestId, app, "APP.REQUESTS_ACTION", businessNodeId, app,
            mapper.writeValueAsString(mapper.createObjectNode()
                .put("actionId", ACTION).put("manifestVersion", "1")));

        JsonNode schema = mapper.readTree("""
            {"type":"object","additionalProperties":false,
             "properties":{"message":{"type":"string"}},"required":["message"]}
            """);
        JsonNode outputSchema = mapper.readTree("""
            {"type":"object","additionalProperties":false,
             "properties":{"humanIdentity":{"type":"string"},"serviceIdentity":{"type":"string"},
                           "appIdentity":{"type":"string"}},
             "required":["humanIdentity","serviceIdentity","appIdentity"]}
            """);
        NodeManifest.Entry entry = new NodeManifest.Entry(ACTION, NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
            NodeManifest.Requirement.REQUIRED, schema, outputSchema);
        gateRegistry.register(new NodeManifest("1", businessNodeId, "APP.BUSINESS_PROFILE", List.of(entry)),
            Map.of(ACTION, (input, context) -> mapper.createObjectNode()
                .put("humanIdentity", context.humanNodeId().toString())
                .put("serviceIdentity", context.serviceNodeId().toString())
                .put("appIdentity", String.valueOf(context.attributes().get("appNodeId")))));

        try {
            // Both tokens are valid, but the HUMAN role has not granted this action.
            var missingHumanGrant = mockMvc.perform(post("/gate/invoke")
                    .header("Authorization", "Bearer " + serviceToken)
                    .header("X-Human-Authorization", "Bearer " + humanToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"action":"test.human.profile","input":{"message":"missing human grant"}}
                        """))
                .andExpect(status().isForbidden())
                .andReturn();
            assertDeniedDecisionAudit(missingHumanGrant, "HUMAN_ACTION_GRANT_MISSING", human.humanIdentityNodeId(), app);

            insertAuthorizationRelation(role.id(), PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                "AUTH.GRANTS_ACTION", businessNodeId,
                mapper.writeValueAsString(mapper.createObjectNode().put("actionId", ACTION)));

            // HUMAN authorization is effective, but the App has no approved capability grant.
            var missingAppGrant = mockMvc.perform(post("/gate/invoke")
                    .header("Authorization", "Bearer " + serviceToken)
                    .header("X-Human-Authorization", "Bearer " + humanToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"action":"test.human.profile","input":{"message":"missing app grant"}}
                        """))
                .andExpect(status().isForbidden())
                .andReturn();
            assertDeniedDecisionAudit(missingAppGrant, "APP_ACTION_GRANT_MISSING", human.humanIdentityNodeId(), app);

            UUID appGrantId = UUID.randomUUID();
            insertAppRelation(appGrantId, app, "APP.GRANTS_ACTION", businessNodeId,
                PlatformBootstrap.PLATFORM_NODE_ID,
                mapper.writeValueAsString(mapper.createObjectNode()
                    .put("actionId", ACTION).put("requestRelationId", requestId.toString())));

            var successfulInvocation = mockMvc.perform(post("/gate/invoke")
                    .header("Authorization", "Bearer " + serviceToken)
                    .header("X-Human-Authorization", "Bearer " + humanToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"action":"test.human.profile","input":{"message":"dual identity"}}
                        """))
                .andExpect(status().isOk())
                .andReturn();
            String response = successfulInvocation.getResponse().getContentAsString();
            UUID correlationId = UUID.fromString(
                successfulInvocation.getResponse().getHeader("X-Correlation-ID"));
            assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM fw_authz_decision_event
                WHERE correlation_id=? AND target_node_id=? AND action_id=? AND decision='ALLOW'
                """, Integer.class, correlationId, businessNodeId, ACTION)).isEqualTo(1);
            JsonNode output = mapper.readTree(response);
            assertThat(output.path("humanIdentity").asText())
                .isEqualTo(human.humanIdentityNodeId().toString());
            assertThat(output.path("serviceIdentity").asText()).isEqualTo(serviceIdentity.toString());
            assertThat(output.path("appIdentity").asText()).isEqualTo(app.toString());

            mockMvc.perform(post("/gate/invoke")
                    .header("Authorization", "Bearer " + serviceToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"action":"test.human.profile","input":{"message":"missing human"}}
                        """))
                .andExpect(status().isUnauthorized());

            mockMvc.perform(post("/gate/invoke")
                    .header("X-Human-Authorization", "Bearer " + humanToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"action":"test.human.profile","input":{"message":"missing service"}}
                        """))
                .andExpect(status().isUnauthorized());

            jdbc.update("""
                UPDATE fw_node_relation SET status='REVOKED',revision=revision+1,updated_at=CURRENT_TIMESTAMP
                WHERE id=?
                """, appGrantId);
            var revokedAppGrant = mockMvc.perform(post("/gate/invoke")
                    .header("Authorization", "Bearer " + serviceToken)
                    .header("X-Human-Authorization", "Bearer " + humanToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"action":"test.human.profile","input":{"message":"revoked app grant"}}
                        """))
                .andExpect(status().isForbidden())
                .andReturn();
            assertDeniedDecisionAudit(revokedAppGrant, "APP_ACTION_GRANT_MISSING", human.humanIdentityNodeId(), app);
        } finally {
            gateRegistry.unregister(businessNodeId);
        }
    }

    private UUID createActiveNode(UUID typeId, String name) {
        var created = nodes.create(new NodeDtos.CreateRequest(typeId,
            PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_NODE_ID, name, null));
        jdbc.update("UPDATE fw_node SET status='ACTIVE',revision=revision+1 WHERE id=?", created.id());
        return created.id();
    }

}
