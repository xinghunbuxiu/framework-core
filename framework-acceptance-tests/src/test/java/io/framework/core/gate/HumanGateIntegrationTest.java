package io.framework.core.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.auth.internal.service.ServiceCredentialService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.authorization.FrameworkActionAuthorization;
import io.framework.core.authorization.HumanAuthorizationContextActions;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeRelationService;
import io.framework.core.node.NodeRelationTestFixtures;
import io.framework.core.node.NodeService;
import io.framework.core.node.NodeTypeDtos;
import io.framework.core.node.NodeTypeService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.testing.HumanLoginRequests;
import io.framework.testing.PostgresTestDatabase;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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

@SpringBootTest(classes = FrameworkCoreApplication.class)
@Import(io.framework.core.authorization.TestAppManifestResolverConfiguration.class)
@AutoConfigureMockMvc
class HumanGateIntegrationTest {

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("framework_human_gate");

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

    @Autowired NodeService nodes;

    @Autowired NodeTypeService nodeTypes;

    @Autowired HumanIdentityService humans;

    @Autowired ServiceCredentialService serviceCredentials;

    @Autowired NodeRelationService nodeRelations;

    @Autowired FrameworkActionAuthorization actionAuthorization;

    @Autowired io.framework.core.authorization.audit.AuthorizationDecisionAuditRepository audits;

    @Autowired GateRegistry gateRegistry;

    @Autowired MockMvc mockMvc;

    @Autowired ObjectMapper mapper;

    @Autowired JdbcTemplate jdbc;

    private UUID businessNodeId;

    private UUID administratorHumanNodeId;

    private long businessNodeRevision;

    private static final String ACTION = "test.human.profile";

    private static final String OTHER_ACTION = "test.human.other";

    private static final String ROLE_ACTION = "test.role.protected";

    private static final String HUMAN_AUTH_ACTION = "test.auth.human-session";

    private static final String SERVICE_AUTH_ACTION = "test.auth.service-credential";

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM fw_auth_gate_delegated_human_assertion");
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
                "DELETE FROM fw_node_attr WHERE node_id NOT IN (?,?)",
                PlatformBootstrap.PLATFORM_NODE_ID,
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        jdbc.update(
                "DELETE FROM fw_node WHERE id NOT IN (?,?)",
                PlatformBootstrap.PLATFORM_NODE_ID,
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        jdbc.update(
                "DELETE FROM fw_node_type WHERE id NOT IN (?,?,?,?,?,?)",
                PlatformBootstrap.PLATFORM_TYPE_ID,
                PlatformBootstrap.APP_TYPE_ID,
                PlatformBootstrap.APP_INSTANCE_TYPE_ID,
                PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                PlatformBootstrap.AUTH_ROLE_TYPE_ID);
        bootstrap.initialize();
        var administrator =
                humans.create(
                        "Gate Credential Administrator",
                        "gate-credential-admin-" + UUID.randomUUID() + "@example.test",
                        "a-strong-password-123");
        administratorHumanNodeId = administrator.humanIdentityNodeId();
        insertAuthorizationRelation(
                administratorHumanNodeId,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                "AUTH.MEMBER_OF",
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                "{}");
        var type =
                nodeTypes.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.test",
                                "BUSINESS_PROFILE",
                                "Business Profile",
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                null,
                                null,
                                null,
                                null,
                                null));
        var businessNode =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                type.id(),
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Business Profile",
                                null));
        businessNodeId = businessNode.id();
        gateRegistry.unregister(businessNodeId);
        businessNodeRevision = businessNode.revision();
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", businessNodeId);
    }

    @Test
    void humanActionAuthorizationRequiresEffectiveMembershipAndExactRoleGrant() throws Exception {
        var identity =
                humans.create(
                        "Authorized Human",
                        "authorized-human@example.com",
                        "a-strong-password-123");
        var role =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Profile Reader",
                                null));
        jdbc.update(
                """
            UPDATE fw_node SET status='ACTIVE',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND type_id=? AND status='PENDING'
            """,
                role.id(),
                PlatformBootstrap.AUTH_ROLE_TYPE_ID);
        JsonNode schema = mapper.readTree("{\"type\":\"object\"}");
        NodeManifest.Entry entry =
                new NodeManifest.Entry(
                        ACTION,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        schema,
                        schema);
        gateRegistry.register(
                new NodeManifest("1", businessNodeId, "APP.BUSINESS_PROFILE", List.of(entry)),
                Map.of(ACTION, (input, context) -> mapper.createObjectNode()));
        var context =
                new AuthenticatedContext(null, null, identity.humanIdentityNodeId(), Map.of());
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                actionAuthorization.authorize(
                                        businessNodeId, ACTION, context, false, true))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        insertAuthorizationRelation(
                identity.humanIdentityNodeId(),
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                "AUTH.MEMBER_OF",
                role.id(),
                "{}");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                actionAuthorization.authorize(
                                        businessNodeId, ACTION, context, false, true))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        insertAuthorizationRelation(
                role.id(),
                PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                "AUTH.GRANTS_ACTION",
                businessNodeId,
                mapper.writeValueAsString(mapper.createObjectNode().put("actionId", ACTION)));
        actionAuthorization.authorize(businessNodeId, ACTION, context, false, true);
        jdbc.update(
                """
            UPDATE fw_node_relation SET status='REVOKED',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE source_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
              AND target_node_id=? AND attributes->>'actionId'=?
            """,
                role.id(),
                businessNodeId,
                ACTION);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                actionAuthorization.authorize(
                                        businessNodeId, ACTION, context, false, true))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertAuditCounts(4, 1, 3);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE target_node_id=? AND action_id=? AND human_node_id=?
              AND reason_code='HUMAN_ACTION_GRANT_MISSING'
            """,
                                Integer.class,
                                businessNodeId,
                                ACTION,
                                identity.humanIdentityNodeId()))
                .isEqualTo(3);
        gateRegistry.unregister(businessNodeId);
    }

    @Test
    void appActionAuthorizationRequiresMatchingActiveApprovalRelation() throws Exception {
        var app =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.APP_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Profile Client App",
                                null));
        jdbc.update(
                """
            UPDATE fw_node SET status='ACTIVE',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND type_id=? AND status='PENDING'
            """,
                app.id(),
                PlatformBootstrap.APP_TYPE_ID);
        var serviceIdentity =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Profile Client Service Identity",
                                null));
        jdbc.update(
                """
            UPDATE fw_node SET status='ACTIVE',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND type_id=? AND status='PENDING'
            """,
                serviceIdentity.id(),
                PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID);
        UUID requestId = UUID.randomUUID();
        var requestAttributes =
                mapper.createObjectNode()
                        .put("actionId", ACTION)
                        .put("manifestVersion", "1")
                        .put("manifestHash", "a".repeat(64));
        insertAppRelation(
                requestId,
                app.id(),
                "APP.REQUESTS_ACTION",
                businessNodeId,
                app.id(),
                requestAttributes.toString());
        var context =
                new AuthenticatedContext(
                        "profile-client",
                        serviceIdentity.id(),
                        null,
                        Map.of("appNodeId", app.id().toString()));
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                actionAuthorization.authorize(
                                        businessNodeId, ACTION, context, true, false))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        UUID grantId = UUID.randomUUID();
        var grantAttributes =
                mapper.createObjectNode()
                        .put("actionId", ACTION)
                        .put("requestRelationId", requestId.toString());
        insertAppRelation(
                grantId,
                app.id(),
                "APP.GRANTS_ACTION",
                businessNodeId,
                PlatformBootstrap.PLATFORM_NODE_ID,
                grantAttributes.toString());
        actionAuthorization.authorize(businessNodeId, ACTION, context, true, false);
        jdbc.update(
                """
            UPDATE fw_node_relation SET status='REVOKED',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=?
            """,
                requestId);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                actionAuthorization.authorize(
                                        businessNodeId, ACTION, context, true, false))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertAuditCounts(3, 1, 2);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE target_node_id=? AND action_id=? AND app_node_id=?
              AND reason_code='APP_ACTION_GRANT_MISSING'
            """,
                                Integer.class,
                                businessNodeId,
                                ACTION,
                                app.id()))
                .isEqualTo(2);
    }

    private void assertDeniedDecisionAudit(
            org.springframework.test.web.servlet.MvcResult result,
            String reasonCode,
            UUID humanNodeId,
            UUID appNodeId) {
        UUID correlationId = UUID.fromString(result.getResponse().getHeader("X-Correlation-ID"));
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE correlation_id=? AND target_node_id=? AND action_id=?
              AND human_node_id=? AND app_node_id=?
              AND decision='DENY' AND reason_code=?
            """,
                                Integer.class,
                                correlationId,
                                businessNodeId,
                                ACTION,
                                humanNodeId,
                                appNodeId,
                                reasonCode))
                .isEqualTo(1);
    }

    private void assertAuditCounts(int total, int allowed, int denied) {
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE target_node_id=? AND action_id=?
            """,
                                Integer.class,
                                businessNodeId,
                                ACTION))
                .isEqualTo(total);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE target_node_id=? AND action_id=? AND decision='ALLOW'
            """,
                                Integer.class,
                                businessNodeId,
                                ACTION))
                .isEqualTo(allowed);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_authz_decision_event
            WHERE target_node_id=? AND action_id=? AND decision='DENY'
            """,
                                Integer.class,
                                businessNodeId,
                                ACTION))
                .isEqualTo(denied);
    }

    private void insertAppRelation(
            UUID id,
            UUID appNodeId,
            String relationType,
            UUID targetNodeId,
            UUID declaredByNodeId,
            String attributes)
            throws Exception {
        var key =
                mapper.createObjectNode()
                        .put("mode", "GLOBAL")
                        .put("sourceNodeTypeId", PlatformBootstrap.APP_TYPE_ID.toString())
                        .put("relationType", relationType)
                        .put("sourceNodeId", appNodeId.toString())
                        .put("targetNodeId", targetNodeId.toString());
        JsonNode relationAttributes = mapper.readTree(attributes);
        JsonNode actionId = relationAttributes.get("actionId");
        if (actionId != null && actionId.isTextual()) key.set("actionId", actionId);
        jdbc.update(
                """
            INSERT INTO fw_node_relation
              (id,source_node_id,source_node_type_id,relation_type,target_node_id,
               declared_by_node_id,status,uniqueness_key,attributes,allow_self,
               valid_from,valid_until,revision,created_at,updated_at)
            VALUES (?,?,?,?,?,?,'ACTIVE',?::jsonb,?::jsonb,false,
                    CURRENT_TIMESTAMP,NULL,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """,
                id,
                appNodeId,
                PlatformBootstrap.APP_TYPE_ID,
                relationType,
                targetNodeId,
                declaredByNodeId,
                mapper.writeValueAsString(key),
                attributes);
    }

    private void insertAuthorizationRelation(
            UUID sourceNodeId,
            UUID sourceNodeTypeId,
            String relationType,
            UUID targetNodeId,
            String attributes) {
        insertAuthorizationRelation(
                sourceNodeId, sourceNodeTypeId, relationType, targetNodeId, attributes, ACTION);
    }

    private void insertAuthorizationRelation(
            UUID sourceNodeId,
            UUID sourceNodeTypeId,
            String relationType,
            UUID targetNodeId,
            String attributes,
            String actionId) {
        String uniquenessKey =
                """
            {"mode":"GLOBAL","sourceNodeTypeId":"%s","relationType":"%s",
             "sourceNodeId":"%s","targetNodeId":"%s"%s}
            """
                        .formatted(
                                sourceNodeTypeId,
                                relationType,
                                sourceNodeId,
                                targetNodeId,
                                "AUTH.GRANTS_ACTION".equals(relationType)
                                        ? ",\"actionId\":\"" + actionId + "\""
                                        : "");
        jdbc.update(
                """
            INSERT INTO fw_node_relation
              (id,source_node_id,source_node_type_id,relation_type,target_node_id,
               declared_by_node_id,status,uniqueness_key,attributes,allow_self,
               valid_from,valid_until,revision,created_at,updated_at)
            VALUES (?,?,?,?,?,?,'ACTIVE',?::jsonb,?::jsonb,false,
                    CURRENT_TIMESTAMP,NULL,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """,
                UUID.randomUUID(),
                sourceNodeId,
                sourceNodeTypeId,
                relationType,
                targetNodeId,
                PlatformBootstrap.PLATFORM_NODE_ID,
                uniquenessKey,
                attributes);
    }

    @Test
    void humanLoginTokenIsAuthenticatedByAuthAndDispatchedByGateToBusinessNode() throws Exception {
        var identity =
                humans.create("Gate Human", "gate-human@example.com", "a-strong-password-123");
        JsonNode login =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/auth/human/login")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        HumanLoginRequests.withCaptcha(
                                                                jdbc,
                                                                """
            {"identifier":"gate-human@example.com","password":"a-strong-password-123"}
            """)))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String accessToken = login.path("accessToken").asText();
        assertThat(accessToken).isNotBlank();
        assertThat(login.path("refreshToken").asText()).isNotBlank();
        JsonNode schema =
                mapper.readTree(
                        """
            {"type":"object","additionalProperties":false,
             "properties":{"requestedBy":{"type":"string"}},
             "required":["requestedBy"]}
            """);
        JsonNode outputSchema =
                mapper.readTree(
                        """
            {"type":"object","additionalProperties":false,
             "properties":{"businessNode":{"type":"string"},"humanIdentity":{"type":"string"}},
             "required":["businessNode","humanIdentity"]}
            """);
        NodeManifest.Entry entry =
                new NodeManifest.Entry(
                        ACTION,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        schema,
                        outputSchema);
        gateRegistry.register(
                new NodeManifest("1", businessNodeId, "APP.BUSINESS_PROFILE", List.of(entry)),
                Map.of(
                        ACTION,
                        (input, context) ->
                                mapper.createObjectNode()
                                        .put("businessNode", businessNodeId.toString())
                                        .put("humanIdentity", context.humanNodeId().toString())));
        try {
            mockMvc.perform(
                            post("/gate/invoke")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.human.profile","input":{"requestedBy":"human"}}
                """))
                    .andExpect(status().isUnauthorized());
            String response =
                    mockMvc.perform(
                                    post("/gate/invoke")
                                            .header(
                                                    "X-Human-Authorization",
                                                    "Bearer " + accessToken)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                {"action":"test.human.profile","input":{"requestedBy":"human"}}
                """))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            JsonNode output = mapper.readTree(response);
            assertThat(output.path("businessNode").asText()).isEqualTo(businessNodeId.toString());
            assertThat(output.path("humanIdentity").asText())
                    .isEqualTo(identity.humanIdentityNodeId().toString());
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
        var human =
                humans.create(
                        "Dual Principal Human",
                        "dual-principal@example.com",
                        "a-strong-password-123");
        var role =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Dual Principal Role",
                                null));
        jdbc.update(
                """
            UPDATE fw_node SET status='ACTIVE',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND type_id=? AND status='PENDING'
            """,
                role.id(),
                PlatformBootstrap.AUTH_ROLE_TYPE_ID);
        insertAuthorizationRelation(
                human.humanIdentityNodeId(),
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                "AUTH.MEMBER_OF",
                role.id(),
                "{}");
        var app = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Dual Principal App");
        var instance =
                createActiveNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Dual Principal Instance");
        var serviceIdentity =
                createActiveNode(
                        PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
                        "Dual Principal Service Identity");
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        app,
                        "SYS.APP_SERVICE_IDENTITY",
                        serviceIdentity,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        instance,
                        "SYS.INSTANCE_OF_APP",
                        app,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        instance,
                        "SYS.INSTANCE_USES_IDENTITY",
                        serviceIdentity,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        var credential = serviceCredentials.create(adminContext(), instance, serviceIdentity, null);
        JsonNode serviceLogin =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/auth/service/token")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        mapper.writeValueAsString(
                                                                Map.of(
                                                                        "clientId",
                                                                        credential.clientId(),
                                                                        "clientSecret",
                                                                        credential
                                                                                .clientSecret()))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String serviceToken = serviceLogin.path("accessToken").asText();
        assertThat(serviceToken).isNotBlank();
        var secondApp =
                createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Second Dual Principal App");
        var secondInstance =
                createActiveNode(
                        PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Second Dual Principal Instance");
        var secondServiceIdentity =
                createActiveNode(
                        PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
                        "Second Dual Principal Service Identity");
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        secondApp,
                        "SYS.APP_SERVICE_IDENTITY",
                        secondServiceIdentity,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        secondInstance,
                        "SYS.INSTANCE_OF_APP",
                        secondApp,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        secondInstance,
                        "SYS.INSTANCE_USES_IDENTITY",
                        secondServiceIdentity,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        var secondCredential =
                serviceCredentials.create(
                        adminContext(), secondInstance, secondServiceIdentity, null);
        JsonNode secondServiceLogin =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/auth/service/token")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        mapper.writeValueAsString(
                                                                Map.of(
                                                                        "clientId",
                                                                        secondCredential.clientId(),
                                                                        "clientSecret",
                                                                        secondCredential
                                                                                .clientSecret()))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String secondServiceToken = secondServiceLogin.path("accessToken").asText();
        assertThat(secondServiceToken).isNotBlank();
        JsonNode humanLogin =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/auth/human/login")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        HumanLoginRequests.withCaptcha(
                                                                jdbc,
                                                                """
            {"identifier":"dual-principal@example.com","password":"a-strong-password-123"}
            """)))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String humanToken = humanLogin.path("accessToken").asText();
        assertThat(humanToken).isNotBlank();
        UUID requestId = UUID.randomUUID();
        insertAppRelation(
                requestId,
                app,
                "APP.REQUESTS_ACTION",
                businessNodeId,
                app,
                mapper.writeValueAsString(
                        mapper.createObjectNode()
                                .put("actionId", ACTION)
                                .put("manifestVersion", "1")
                                .put("manifestHash", "a".repeat(64))));
        UUID secondRequestId = UUID.randomUUID();
        insertAppRelation(
                secondRequestId,
                secondApp,
                "APP.REQUESTS_ACTION",
                businessNodeId,
                secondApp,
                mapper.writeValueAsString(
                        mapper.createObjectNode()
                                .put("actionId", ACTION)
                                .put("manifestVersion", "1")
                                .put("manifestHash", "a".repeat(64))));
        JsonNode schema =
                mapper.readTree(
                        """
            {"type":"object","additionalProperties":false,
             "properties":{"message":{"type":"string"}},"required":["message"]}
            """);
        JsonNode outputSchema =
                mapper.readTree(
                        """
            {"type":"object","additionalProperties":false,
             "properties":{"humanIdentity":{"type":"string"},"serviceIdentity":{"type":"string"},
                           "appIdentity":{"type":"string"}},
             "required":["humanIdentity","serviceIdentity","appIdentity"]}
            """);
        NodeManifest.Entry entry =
                new NodeManifest.Entry(
                        ACTION,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        schema,
                        outputSchema);
        NodeManifest.Entry otherEntry =
                new NodeManifest.Entry(
                        OTHER_ACTION,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        schema,
                        outputSchema);
        gateRegistry.register(
                new NodeManifest(
                        "1", businessNodeId, "APP.BUSINESS_PROFILE", List.of(entry, otherEntry)),
                Map.of(
                        ACTION,
                        (input, context) ->
                                mapper.createObjectNode()
                                        .put("humanIdentity", context.humanNodeId().toString())
                                        .put("serviceIdentity", context.serviceNodeId().toString())
                                        .put(
                                                "appIdentity",
                                                String.valueOf(
                                                        context.attributes().get("appNodeId"))),
                        OTHER_ACTION,
                        (input, context) ->
                                mapper.createObjectNode()
                                        .put("humanIdentity", context.humanNodeId().toString())
                                        .put("serviceIdentity", context.serviceNodeId().toString())
                                        .put(
                                                "appIdentity",
                                                String.valueOf(
                                                        context.attributes().get("appNodeId")))));
        try {
            // Both tokens are valid, but the HUMAN role has not granted this action.
            var missingHumanGrant =
                    mockMvc.perform(
                                    post("/gate/invoke")
                                            .header("Authorization", "Bearer " + serviceToken)
                                            .header("X-Human-Authorization", "Bearer " + humanToken)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                {"action":"test.human.profile","input":{"message":"missing human grant"}}
                """))
                            .andExpect(status().isForbidden())
                            .andReturn();
            assertDeniedDecisionAudit(
                    missingHumanGrant,
                    "HUMAN_ACTION_GRANT_MISSING",
                    human.humanIdentityNodeId(),
                    app);
            insertAuthorizationRelation(
                    role.id(),
                    PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                    "AUTH.GRANTS_ACTION",
                    businessNodeId,
                    mapper.writeValueAsString(mapper.createObjectNode().put("actionId", ACTION)));
            // HUMAN authorization is effective, but the App has no approved capability grant.
            var missingAppGrant =
                    mockMvc.perform(
                                    post("/gate/invoke")
                                            .header("Authorization", "Bearer " + serviceToken)
                                            .header("X-Human-Authorization", "Bearer " + humanToken)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                {"action":"test.human.profile","input":{"message":"missing app grant"}}
                """))
                            .andExpect(status().isForbidden())
                            .andReturn();
            assertDeniedDecisionAudit(
                    missingAppGrant, "APP_ACTION_GRANT_MISSING", human.humanIdentityNodeId(), app);
            UUID appGrantId = UUID.randomUUID();
            insertAppRelation(
                    appGrantId,
                    app,
                    "APP.GRANTS_ACTION",
                    businessNodeId,
                    PlatformBootstrap.PLATFORM_NODE_ID,
                    mapper.writeValueAsString(
                            mapper.createObjectNode()
                                    .put("actionId", ACTION)
                                    .put("requestRelationId", requestId.toString())));
            var successfulInvocation =
                    mockMvc.perform(
                                    post("/gate/invoke")
                                            .header("Authorization", "Bearer " + serviceToken)
                                            .header("X-Human-Authorization", "Bearer " + humanToken)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                {"action":"test.human.profile","input":{"message":"dual identity"}}
                """))
                            .andExpect(status().isOk())
                            .andReturn();
            String response = successfulInvocation.getResponse().getContentAsString();
            UUID correlationId =
                    UUID.fromString(
                            successfulInvocation.getResponse().getHeader("X-Correlation-ID"));
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_authz_decision_event
                WHERE correlation_id=? AND target_node_id=? AND action_id=? AND decision='ALLOW'
                """,
                                    Integer.class,
                                    correlationId,
                                    businessNodeId,
                                    ACTION))
                    .isEqualTo(1);
            JsonNode output = mapper.readTree(response);
            assertThat(output.path("humanIdentity").asText())
                    .isEqualTo(human.humanIdentityNodeId().toString());
            assertThat(output.path("serviceIdentity").asText())
                    .isEqualTo(serviceIdentity.toString());
            assertThat(output.path("appIdentity").asText()).isEqualTo(app.toString());
            // The second App has requested the same action, but the first App's approved grant
            // must not authorize the second App's SERVICE principal.
            var wrongAppGrant =
                    mockMvc.perform(
                                    post("/gate/invoke")
                                            .header("Authorization", "Bearer " + secondServiceToken)
                                            .header("X-Human-Authorization", "Bearer " + humanToken)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                {"action":"test.human.profile","input":{"message":"cross-app grant attempt"}}
                """))
                            .andExpect(status().isForbidden())
                            .andReturn();
            assertDeniedDecisionAudit(
                    wrongAppGrant,
                    "APP_ACTION_GRANT_MISSING",
                    human.humanIdentityNodeId(),
                    secondApp);
            // The HUMAN role grants this second action, but App A requested and received
            // only the original action. Its original App grant must not carry over.
            insertAuthorizationRelation(
                    role.id(),
                    PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                    "AUTH.GRANTS_ACTION",
                    businessNodeId,
                    mapper.writeValueAsString(
                            mapper.createObjectNode().put("actionId", OTHER_ACTION)),
                    OTHER_ACTION);
            var wrongActionGrant =
                    mockMvc.perform(
                                    post("/gate/invoke")
                                            .header("Authorization", "Bearer " + serviceToken)
                                            .header("X-Human-Authorization", "Bearer " + humanToken)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                {"action":"test.human.other","input":{"message":"cross-action grant attempt"}}
                """))
                            .andExpect(status().isForbidden())
                            .andReturn();
            UUID wrongActionCorrelation =
                    UUID.fromString(wrongActionGrant.getResponse().getHeader("X-Correlation-ID"));
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_authz_decision_event
                WHERE correlation_id=? AND target_node_id=? AND action_id=?
                  AND decision='DENY' AND reason_code='APP_ACTION_GRANT_MISSING'
                """,
                                    Integer.class,
                                    wrongActionCorrelation,
                                    businessNodeId,
                                    OTHER_ACTION))
                    .isEqualTo(1);
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("Authorization", "Bearer " + serviceToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.human.profile","input":{"message":"missing human"}}
                """))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("X-Human-Authorization", "Bearer " + humanToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.human.profile","input":{"message":"missing service"}}
                """))
                    .andExpect(status().isUnauthorized());
            jdbc.update(
                    """
                UPDATE fw_node_relation SET status='REVOKED',revision=revision+1,updated_at=CURRENT_TIMESTAMP
                WHERE id=?
                """,
                    appGrantId);
            var revokedAppGrant =
                    mockMvc.perform(
                                    post("/gate/invoke")
                                            .header("Authorization", "Bearer " + serviceToken)
                                            .header("X-Human-Authorization", "Bearer " + humanToken)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                {"action":"test.human.profile","input":{"message":"revoked app grant"}}
                """))
                            .andExpect(status().isForbidden())
                            .andReturn();
            assertDeniedDecisionAudit(
                    revokedAppGrant, "APP_ACTION_GRANT_MISSING", human.humanIdentityNodeId(), app);
        } finally {
            gateRegistry.unregister(businessNodeId);
        }
    }

    @Test
    void revokedAndExpiredHumanSessionsAndServiceCredentialsFailAtGateInvocation()
            throws Exception {
        var human =
                humans.create(
                        "Session Boundary Human",
                        "session-boundary@example.com",
                        "a-strong-password-123");
        JsonNode firstHumanLogin =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/auth/human/login")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        HumanLoginRequests.withCaptcha(
                                                                jdbc,
                                                                """
            {"identifier":"session-boundary@example.com","password":"a-strong-password-123"}
            """)))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String firstHumanToken = firstHumanLogin.path("accessToken").asText();
        UUID app = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Session Boundary App");
        UUID instance =
                createActiveNode(
                        PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Session Boundary Instance");
        UUID serviceIdentity =
                createActiveNode(
                        PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
                        "Session Boundary Service Identity");
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        app,
                        "SYS.APP_SERVICE_IDENTITY",
                        serviceIdentity,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        instance,
                        "SYS.INSTANCE_OF_APP",
                        app,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        instance,
                        "SYS.INSTANCE_USES_IDENTITY",
                        serviceIdentity,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        var credential = serviceCredentials.create(adminContext(), instance, serviceIdentity, null);
        String firstServiceToken =
                mapper.readTree(
                                mockMvc.perform(
                                                post("/auth/service/token")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                mapper.writeValueAsString(
                                                                        Map.of(
                                                                                "clientId",
                                                                                credential
                                                                                        .clientId(),
                                                                                "clientSecret",
                                                                                credential
                                                                                        .clientSecret()))))
                                        .andExpect(status().isOk())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .path("accessToken")
                        .asText();
        var sessionResponse =
                mockMvc.perform(
                                get("/auth/human/session")
                                        .header("Authorization", "Bearer " + firstHumanToken))
                        .andExpect(status().isOk())
                        .andExpect(header().string("Cache-Control", "no-store"))
                        .andReturn()
                        .getResponse();
        JsonNode sessionInfo = mapper.readTree(sessionResponse.getContentAsString());
        assertThat(sessionInfo.size()).isEqualTo(2);
        assertThat(sessionInfo.path("humanNodeId").asText())
                .isEqualTo(human.humanIdentityNodeId().toString());
        assertThat(sessionInfo.path("sessionId").asText())
                .isEqualTo(firstHumanLogin.path("sessionId").asText());
        mockMvc.perform(get("/auth/human/session")).andExpect(status().isUnauthorized());
        mockMvc.perform(
                        get("/auth/human/session")
                                .header("Authorization", "Bearer " + firstServiceToken))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(
                        post("/gate/invoke")
                                .header("Authorization", "Bearer " + firstServiceToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        mapper.writeValueAsString(
                                                Map.of(
                                                        "action",
                                                        HumanAuthorizationContextActions.ACTION,
                                                        "input",
                                                        Map.of()))))
                .andExpect(status().isUnauthorized());
        JsonNode inputSchema =
                mapper.readTree("{\"type\":\"object\",\"additionalProperties\":false}");
        JsonNode outputSchema =
                mapper.readTree(
                        """
            {"type":"object","additionalProperties":false,
             "properties":{"ok":{"type":"boolean"}},"required":["ok"]}
            """);
        NodeManifest.Entry humanEntry =
                new NodeManifest.Entry(
                        HUMAN_AUTH_ACTION,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        inputSchema,
                        outputSchema);
        NodeManifest.Entry serviceEntry =
                new NodeManifest.Entry(
                        SERVICE_AUTH_ACTION,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        inputSchema,
                        outputSchema);
        gateRegistry.register(
                new NodeManifest(
                        "1",
                        businessNodeId,
                        "APP.BUSINESS_PROFILE",
                        List.of(humanEntry, serviceEntry)),
                Map.of(
                        HUMAN_AUTH_ACTION,
                        (input, context) -> mapper.createObjectNode().put("ok", true),
                        SERVICE_AUTH_ACTION,
                        (input, context) -> mapper.createObjectNode().put("ok", true)));
        try {
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("X-Human-Authorization", "Bearer " + firstHumanToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.auth.human-session","input":{}}
                """))
                    .andExpect(status().isOk());
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("Authorization", "Bearer " + firstServiceToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.auth.service-credential","input":{}}
                """))
                    .andExpect(status().isOk());
            mockMvc.perform(
                            post("/auth/human/logout")
                                    .header("Authorization", "Bearer " + firstHumanToken))
                    .andExpect(status().isOk());
            mockMvc.perform(
                            get("/auth/human/session")
                                    .header("Authorization", "Bearer " + firstHumanToken))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("X-Human-Authorization", "Bearer " + firstHumanToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.auth.human-session","input":{}}
                """))
                    .andExpect(status().isUnauthorized());
            JsonNode expiringHumanLogin =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/auth/human/login")
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            HumanLoginRequests.withCaptcha(
                                                                    jdbc,
                                                                    """
                {"identifier":"session-boundary@example.com","password":"a-strong-password-123"}
                """)))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            String expiringHumanToken = expiringHumanLogin.path("accessToken").asText();
            UUID expiringSessionId = UUID.fromString(expiringHumanLogin.path("sessionId").asText());
            jdbc.update(
                    """
                UPDATE fw_auth_human_session
                SET expires_at=CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE id=?
                """,
                    expiringSessionId);
            mockMvc.perform(
                            get("/auth/human/session")
                                    .header("Authorization", "Bearer " + expiringHumanToken))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("X-Human-Authorization", "Bearer " + expiringHumanToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.auth.human-session","input":{}}
                """))
                    .andExpect(status().isUnauthorized());
            serviceCredentials.revoke(adminContext(), credential.id(), credential.revision());
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("Authorization", "Bearer " + firstServiceToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.auth.service-credential","input":{}}
                """))
                    .andExpect(status().isUnauthorized());
            var expiringCredential =
                    serviceCredentials.create(
                            adminContext(),
                            instance,
                            serviceIdentity,
                            OffsetDateTime.now().plusHours(1));
            String expiringServiceToken =
                    mapper.readTree(
                                    mockMvc.perform(
                                                    post("/auth/service/token")
                                                            .contentType(MediaType.APPLICATION_JSON)
                                                            .content(
                                                                    mapper.writeValueAsString(
                                                                            Map.of(
                                                                                    "clientId",
                                                                                    expiringCredential
                                                                                            .clientId(),
                                                                                    "clientSecret",
                                                                                    expiringCredential
                                                                                            .clientSecret()))))
                                            .andExpect(status().isOk())
                                            .andReturn()
                                            .getResponse()
                                            .getContentAsString())
                            .path("accessToken")
                            .asText();
            jdbc.update(
                    """
                UPDATE fw_auth_client_credential
                SET expires_at=CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE id=?
                """,
                    expiringCredential.id());
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("Authorization", "Bearer " + expiringServiceToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.auth.service-credential","input":{}}
                """))
                    .andExpect(status().isUnauthorized());
        } finally {
            gateRegistry.unregister(businessNodeId);
        }
    }

    @Test
    void roleAdministrationActionsRequirePlatformAdministratorAndControlHumanInvocation()
            throws Exception {
        var admin =
                humans.create(
                        "Role Administrator", "role-admin@example.com", "a-strong-password-123");
        var subject =
                humans.create("Role Subject", "role-subject@example.com", "a-strong-password-123");
        insertAuthorizationRelation(
                admin.humanIdentityNodeId(),
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                "AUTH.MEMBER_OF",
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                "{}");
        for (String action :
                List.of(
                        "auth.role.create",
                        "auth.role.membership.assign",
                        "auth.role.action.grant",
                        "auth.role.membership.revoke",
                        "auth.role.action.revoke",
                        "auth.role.membership.get",
                        "auth.role.action.get")) {
            insertAuthorizationRelation(
                    PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                    PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                    "AUTH.GRANTS_ACTION",
                    PlatformBootstrap.AUTH_NODE_ID,
                    mapper.writeValueAsString(mapper.createObjectNode().put("actionId", action)),
                    action);
        }
        JsonNode schema = mapper.readTree("{\"type\":\"object\",\"additionalProperties\":false}");
        JsonNode outputSchema =
                mapper.readTree(
                        """
            {"type":"object","additionalProperties":false,
             "properties":{"allowed":{"type":"boolean"}},"required":["allowed"]}
            """);
        NodeManifest.Entry protectedEntry =
                new NodeManifest.Entry(
                        ROLE_ACTION,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        schema,
                        outputSchema);
        gateRegistry.register(
                new NodeManifest(
                        "1", businessNodeId, "APP.BUSINESS_PROFILE", List.of(protectedEntry)),
                Map.of(
                        ROLE_ACTION,
                        (input, context) -> mapper.createObjectNode().put("allowed", true)));
        String adminToken =
                mapper.readTree(
                                mockMvc.perform(
                                                post("/auth/human/login")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                HumanLoginRequests.withCaptcha(
                                                                        jdbc,
                                                                        """
            {"identifier":"role-admin@example.com","password":"a-strong-password-123"}
            """)))
                                        .andExpect(status().isOk())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .path("accessToken")
                        .asText();
        String subjectToken =
                mapper.readTree(
                                mockMvc.perform(
                                                post("/auth/human/login")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                HumanLoginRequests.withCaptcha(
                                                                        jdbc,
                                                                        """
            {"identifier":"role-subject@example.com","password":"a-strong-password-123"}
            """)))
                                        .andExpect(status().isOk())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .path("accessToken")
                        .asText();
        try {
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("X-Human-Authorization", "Bearer " + subjectToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"auth.role.create","input":{"name":"Unauthorized Role"}}
                """))
                    .andExpect(status().isForbidden());
            UUID roleId =
                    UUID.fromString(
                            mapper.readTree(
                                            mockMvc.perform(
                                                            post("/gate/invoke")
                                                                    .header(
                                                                            "X-Human-Authorization",
                                                                            "Bearer " + adminToken)
                                                                    .contentType(
                                                                            MediaType
                                                                                    .APPLICATION_JSON)
                                                                    .content(
                                                                            """
                {"action":"auth.role.create","input":{"name":"Gate Managed Role"}}
                """))
                                                    .andExpect(status().isOk())
                                                    .andReturn()
                                                    .getResponse()
                                                    .getContentAsString())
                                    .asText());
            JsonNode membership =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.role.membership.assign",
                                                                            "input",
                                                                            Map.of(
                                                                                    "humanNodeId",
                                                                                    subject.humanIdentityNodeId()
                                                                                            .toString(),
                                                                                    "roleNodeId",
                                                                                    roleId
                                                                                            .toString())))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            UUID membershipId = UUID.fromString(membership.path("id").asText());
            assertThat(membership.path("status").asText()).isEqualTo("ACTIVE");
            JsonNode permission =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.role.action.grant",
                                                                            "input",
                                                                            Map.of(
                                                                                    "roleNodeId",
                                                                                    roleId
                                                                                            .toString(),
                                                                                    "action",
                                                                                    ROLE_ACTION)))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            UUID permissionId = UUID.fromString(permission.path("id").asText());
            assertThat(permission.path("action").asText()).isEqualTo(ROLE_ACTION);
            assertThat(permission.path("status").asText()).isEqualTo("ACTIVE");
            JsonNode membershipRead =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.role.membership.get",
                                                                            "input",
                                                                            Map.of(
                                                                                    "membershipId",
                                                                                    membershipId
                                                                                            .toString())))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            assertThat(membershipRead.path("grantedByHumanNodeId").asText())
                    .isEqualTo(admin.humanIdentityNodeId().toString());
            JsonNode permissionRead =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.role.action.get",
                                                                            "input",
                                                                            Map.of(
                                                                                    "permissionId",
                                                                                    permissionId
                                                                                            .toString())))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            assertThat(permissionRead.path("roleNodeId").asText()).isEqualTo(roleId.toString());
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("X-Human-Authorization", "Bearer " + subjectToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.role.protected","input":{}}
                """))
                    .andExpect(status().isOk());
            Long membershipRevision =
                    jdbc.queryForObject(
                            "SELECT revision FROM fw_node_relation WHERE id=?",
                            Long.class,
                            membershipId);
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("X-Human-Authorization", "Bearer " + adminToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            mapper.writeValueAsString(
                                                    Map.of(
                                                            "action",
                                                            "auth.role.membership.revoke",
                                                            "input",
                                                            Map.of(
                                                                    "membershipId",
                                                                    membershipId.toString(),
                                                                    "expectedRevision",
                                                                    membershipRevision)))))
                    .andExpect(status().isOk());
            var deniedAfterMembershipRevoke =
                    mockMvc.perform(
                                    post("/gate/invoke")
                                            .header(
                                                    "X-Human-Authorization",
                                                    "Bearer " + subjectToken)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                {"action":"test.role.protected","input":{}}
                """))
                            .andExpect(status().isForbidden())
                            .andReturn();
            UUID membershipDenyCorrelation =
                    UUID.fromString(
                            deniedAfterMembershipRevoke
                                    .getResponse()
                                    .getHeader("X-Correlation-ID"));
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_authz_decision_event
                WHERE correlation_id=? AND target_node_id=? AND action_id=?
                  AND human_node_id=? AND decision='DENY'
                  AND reason_code='HUMAN_ACTION_GRANT_MISSING'
                """,
                                    Integer.class,
                                    membershipDenyCorrelation,
                                    businessNodeId,
                                    ROLE_ACTION,
                                    subject.humanIdentityNodeId()))
                    .isEqualTo(1);
            Long permissionRevision =
                    jdbc.queryForObject(
                            "SELECT revision FROM fw_node_relation WHERE id=?",
                            Long.class,
                            permissionId);
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("X-Human-Authorization", "Bearer " + adminToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            mapper.writeValueAsString(
                                                    Map.of(
                                                            "action",
                                                            "auth.role.action.revoke",
                                                            "input",
                                                            Map.of(
                                                                    "permissionId",
                                                                    permissionId.toString(),
                                                                    "expectedRevision",
                                                                    permissionRevision)))))
                    .andExpect(status().isOk());
            JsonNode revokedMembership =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.role.membership.get",
                                                                            "input",
                                                                            Map.of(
                                                                                    "membershipId",
                                                                                    membershipId
                                                                                            .toString())))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            assertThat(revokedMembership.path("status").asText()).isEqualTo("REVOKED");
            JsonNode revokedPermission =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.role.action.get",
                                                                            "input",
                                                                            Map.of(
                                                                                    "permissionId",
                                                                                    permissionId
                                                                                            .toString())))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            assertThat(revokedPermission.path("status").asText()).isEqualTo("REVOKED");
        } finally {
            gateRegistry.unregister(businessNodeId);
        }
    }

    @Test
    void appActionRequestApprovalAndRevocationCompleteThroughAuthGate() throws Exception {
        var admin =
                humans.create(
                        "App Review Administrator",
                        "app-review-admin@example.com",
                        "a-strong-password-123");
        insertAuthorizationRelation(
                admin.humanIdentityNodeId(),
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                "AUTH.MEMBER_OF",
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                "{}");
        for (String action :
                List.of(
                        "auth.app-action-request.review",
                        "auth.app-action-grant.revoke",
                        "auth.app-action-request.get-review",
                        "auth.app.suspend",
                        "auth.app.resume")) {
            insertAuthorizationRelation(
                    PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                    PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                    "AUTH.GRANTS_ACTION",
                    PlatformBootstrap.AUTH_NODE_ID,
                    mapper.writeValueAsString(mapper.createObjectNode().put("actionId", action)),
                    action);
        }
        UUID app = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Governed App");
        UUID instance =
                createActiveNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Governed App Instance");
        UUID serviceIdentity =
                createActiveNode(
                        PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
                        "Governed App Service Identity");
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        app,
                        "SYS.APP_SERVICE_IDENTITY",
                        serviceIdentity,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        instance,
                        "SYS.INSTANCE_OF_APP",
                        app,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        instance,
                        "SYS.INSTANCE_USES_IDENTITY",
                        serviceIdentity,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        var credential = serviceCredentials.create(adminContext(), instance, serviceIdentity, null);
        String serviceToken =
                mapper.readTree(
                                mockMvc.perform(
                                                post("/auth/service/token")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                mapper.writeValueAsString(
                                                                        Map.of(
                                                                                "clientId",
                                                                                credential
                                                                                        .clientId(),
                                                                                "clientSecret",
                                                                                credential
                                                                                        .clientSecret()))))
                                        .andExpect(status().isOk())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .path("accessToken")
                        .asText();
        String adminToken =
                mapper.readTree(
                                mockMvc.perform(
                                                post("/auth/human/login")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                HumanLoginRequests.withCaptcha(
                                                                        jdbc,
                                                                        """
            {"identifier":"app-review-admin@example.com","password":"a-strong-password-123"}
            """)))
                                        .andExpect(status().isOk())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .path("accessToken")
                        .asText();
        JsonNode schema = mapper.readTree("{\"type\":\"object\",\"additionalProperties\":false}");
        JsonNode outputSchema =
                mapper.readTree(
                        """
            {"type":"object","additionalProperties":false,
             "properties":{"result":{"type":"string"}},"required":["result"]}
            """);
        NodeManifest.Entry protectedEntry =
                new NodeManifest.Entry(
                        ACTION,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        schema,
                        outputSchema);
        gateRegistry.register(
                new NodeManifest(
                        "1", businessNodeId, "APP.BUSINESS_PROFILE", List.of(protectedEntry)),
                Map.of(
                        ACTION,
                        (input, context) -> mapper.createObjectNode().put("result", "executed")));
        try {
            JsonNode submitted =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "Authorization",
                                                            "Bearer " + serviceToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            """
                {"action":"auth.app-action-request.submit",
                 "input":{"actionId":"test.human.profile","manifestVersion":"1"}}
                """))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            UUID requestRelationId = UUID.fromString(submitted.path("id").asText());
            var beforeApproval =
                    mockMvc.perform(
                                    post("/gate/invoke")
                                            .header("Authorization", "Bearer " + serviceToken)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                {"action":"test.human.profile","input":{}}
                """))
                            .andExpect(status().isForbidden())
                            .andReturn();
            UUID beforeApprovalCorrelation =
                    UUID.fromString(beforeApproval.getResponse().getHeader("X-Correlation-ID"));
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_authz_decision_event
                WHERE correlation_id=? AND target_node_id=? AND action_id=?
                  AND app_node_id=? AND decision='DENY'
                  AND reason_code='APP_ACTION_GRANT_MISSING'
                """,
                                    Integer.class,
                                    beforeApprovalCorrelation,
                                    businessNodeId,
                                    ACTION,
                                    app))
                    .isEqualTo(1);
            JsonNode review =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.app-action-request.review",
                                                                            "input",
                                                                            Map.of(
                                                                                    "requestRelationId",
                                                                                    requestRelationId
                                                                                            .toString(),
                                                                                    "decision",
                                                                                    "APPROVED",
                                                                                    "reason",
                                                                                    "Approved for integration test")))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            UUID grantRelationId = UUID.fromString(review.path("grantRelationId").asText());
            assertThat(review.path("decision").asText()).isEqualTo("APPROVED");
            JsonNode invocation =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "Authorization",
                                                            "Bearer " + serviceToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            """
                {"action":"test.human.profile","input":{}}
                """))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            assertThat(invocation.path("result").asText()).isEqualTo("executed");
            JsonNode suspended =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.app.suspend",
                                                                            "input",
                                                                            Map.of(
                                                                                    "appNodeId",
                                                                                    app.toString(),
                                                                                    "reason",
                                                                                    "Suspension lifecycle integration test")))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            UUID suspensionRelationId =
                    UUID.fromString(suspended.path("suspensionRelationId").asText());
            Long suspensionRevision = suspended.path("revision").asLong();
            assertThat(suspended.path("status").asText()).isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_node_relation_audit_event
                WHERE relation_id=? AND actor_kind='HUMAN' AND actor_node_id=?
                  AND operation='CREATE' AND decision='ALLOW'
                """,
                                    Integer.class,
                                    suspensionRelationId,
                                    admin.humanIdentityNodeId()))
                    .isEqualTo(1);
            UUID secondApp = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Second Governed App");
            JsonNode secondSuspended =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.app.suspend",
                                                                            "input",
                                                                            Map.of(
                                                                                    "appNodeId",
                                                                                    secondApp
                                                                                            .toString(),
                                                                                    "reason",
                                                                                    "Independent App suspension test")))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            UUID secondSuspensionRelationId =
                    UUID.fromString(secondSuspended.path("suspensionRelationId").asText());
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_node_relation
                WHERE relation_type='APP.SUSPENDED' AND status='ACTIVE'
                  AND target_node_id=? AND declared_by_node_id=?
                """,
                                    Integer.class,
                                    PlatformBootstrap.PLATFORM_NODE_ID,
                                    PlatformBootstrap.PLATFORM_NODE_ID))
                    .isEqualTo(2);
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("Authorization", "Bearer " + serviceToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.human.profile","input":{}}
                """))
                    .andExpect(status().isForbidden());
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_auth_client_credential WHERE client_id=?
                """,
                                    String.class,
                                    credential.clientId()))
                    .isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_node_relation WHERE id=?
                """,
                                    String.class,
                                    grantRelationId))
                    .isEqualTo("ACTIVE");
            JsonNode resumed =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.app.resume",
                                                                            "input",
                                                                            Map.of(
                                                                                    "suspensionRelationId",
                                                                                    suspensionRelationId
                                                                                            .toString(),
                                                                                    "expectedRevision",
                                                                                    suspensionRevision)))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            assertThat(resumed.path("status").asText()).isEqualTo("REVOKED");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_node_relation WHERE id=?
                """,
                                    String.class,
                                    secondSuspensionRelationId))
                    .isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_node_relation_audit_event
                WHERE relation_id=? AND actor_kind='HUMAN' AND actor_node_id=?
                  AND operation='REVOKE' AND decision='ALLOW'
                """,
                                    Integer.class,
                                    suspensionRelationId,
                                    admin.humanIdentityNodeId()))
                    .isEqualTo(1);
            JsonNode resumedInvocation =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "Authorization",
                                                            "Bearer " + serviceToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            """
                {"action":"test.human.profile","input":{}}
                """))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            assertThat(resumedInvocation.path("result").asText()).isEqualTo("executed");
            Long grantRevision =
                    jdbc.queryForObject(
                            "SELECT revision FROM fw_node_relation WHERE id=?",
                            Long.class,
                            grantRelationId);
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("X-Human-Authorization", "Bearer " + adminToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            mapper.writeValueAsString(
                                                    Map.of(
                                                            "action",
                                                            "auth.app-action-grant.revoke",
                                                            "input",
                                                            Map.of(
                                                                    "grantRelationId",
                                                                    grantRelationId.toString(),
                                                                    "expectedRevision",
                                                                    grantRevision)))))
                    .andExpect(status().isOk());
            var afterRevocation =
                    mockMvc.perform(
                                    post("/gate/invoke")
                                            .header("Authorization", "Bearer " + serviceToken)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                {"action":"test.human.profile","input":{}}
                """))
                            .andExpect(status().isForbidden())
                            .andReturn();
            UUID afterRevocationCorrelation =
                    UUID.fromString(afterRevocation.getResponse().getHeader("X-Correlation-ID"));
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_authz_decision_event
                WHERE correlation_id=? AND target_node_id=? AND action_id=?
                  AND app_node_id=? AND decision='DENY'
                  AND reason_code='APP_ACTION_GRANT_MISSING'
                """,
                                    Integer.class,
                                    afterRevocationCorrelation,
                                    businessNodeId,
                                    ACTION,
                                    app))
                    .isEqualTo(1);
            JsonNode persistedReview =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.app-action-request.get-review",
                                                                            "input",
                                                                            Map.of(
                                                                                    "requestRelationId",
                                                                                    requestRelationId
                                                                                            .toString())))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            assertThat(persistedReview.path("decision").asText()).isEqualTo("APPROVED");
            assertThat(persistedReview.path("grantRelationId").asText())
                    .isEqualTo(grantRelationId.toString());
            JsonNode secondSubmitted =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "Authorization",
                                                            "Bearer " + serviceToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            """
                {"action":"auth.app-action-request.submit",
                 "input":{"actionId":"test.human.profile","manifestVersion":"1"}}
                """))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            UUID rejectedRequestId = UUID.fromString(secondSubmitted.path("id").asText());
            JsonNode rejectedReview =
                    mapper.readTree(
                            mockMvc.perform(
                                            post("/gate/invoke")
                                                    .header(
                                                            "X-Human-Authorization",
                                                            "Bearer " + adminToken)
                                                    .contentType(MediaType.APPLICATION_JSON)
                                                    .content(
                                                            mapper.writeValueAsString(
                                                                    Map.of(
                                                                            "action",
                                                                            "auth.app-action-request.review",
                                                                            "input",
                                                                            Map.of(
                                                                                    "requestRelationId",
                                                                                    rejectedRequestId
                                                                                            .toString(),
                                                                                    "decision",
                                                                                    "REJECTED",
                                                                                    "reason",
                                                                                    "Rejected for integration test")))))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
            assertThat(rejectedReview.path("decision").asText()).isEqualTo("REJECTED");
            assertThat(rejectedReview.path("grantRelationId").isNull()).isTrue();
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_node_relation_audit_event
                WHERE relation_id=? AND operation='REVOKE' AND decision='ALLOW'
                  AND decision_context->>'operation'='REJECT_REQUEST'
                """,
                                    Integer.class,
                                    rejectedRequestId))
                    .isEqualTo(1);
        } finally {
            gateRegistry.unregister(businessNodeId);
        }
    }

    @Test
    void auditReadGateScopesHumanAppAndAdministratorReadersIndependently() throws Exception {
        var humanA =
                humans.create(
                        "Audit Human A", "audit-human-a@example.com", "a-strong-password-123");
        var humanB =
                humans.create(
                        "Audit Human B", "audit-human-b@example.com", "a-strong-password-123");
        var admin =
                humans.create(
                        "Audit Administrator", "audit-admin@example.com", "a-strong-password-123");
        insertAuthorizationRelation(
                admin.humanIdentityNodeId(),
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                "AUTH.MEMBER_OF",
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                "{}");
        UUID appA = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Audit App A");
        UUID instanceA =
                createActiveNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Audit Instance A");
        UUID serviceA =
                createActiveNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Audit Service A");
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        appA,
                        "SYS.APP_SERVICE_IDENTITY",
                        serviceA,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        instanceA,
                        "SYS.INSTANCE_OF_APP",
                        appA,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        instanceA,
                        "SYS.INSTANCE_USES_IDENTITY",
                        serviceA,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        UUID appB = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Audit App B");
        UUID instanceB =
                createActiveNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Audit Instance B");
        UUID serviceB =
                createActiveNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Audit Service B");
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        appB,
                        "SYS.APP_SERVICE_IDENTITY",
                        serviceB,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        instanceB,
                        "SYS.INSTANCE_OF_APP",
                        appB,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        NodeRelationTestFixtures.createSystem(
                nodeRelations,
                new io.framework.core.node.NodeRelationDtos.CreateRequest(
                        instanceB,
                        "SYS.INSTANCE_USES_IDENTITY",
                        serviceB,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        var credentialA = serviceCredentials.create(adminContext(), instanceA, serviceA, null);
        var credentialB = serviceCredentials.create(adminContext(), instanceB, serviceB, null);
        String serviceTokenA =
                mapper.readTree(
                                mockMvc.perform(
                                                post("/auth/service/token")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                mapper.writeValueAsString(
                                                                        Map.of(
                                                                                "clientId",
                                                                                credentialA
                                                                                        .clientId(),
                                                                                "clientSecret",
                                                                                credentialA
                                                                                        .clientSecret()))))
                                        .andExpect(status().isOk())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .path("accessToken")
                        .asText();
        String serviceTokenB =
                mapper.readTree(
                                mockMvc.perform(
                                                post("/auth/service/token")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                mapper.writeValueAsString(
                                                                        Map.of(
                                                                                "clientId",
                                                                                credentialB
                                                                                        .clientId(),
                                                                                "clientSecret",
                                                                                credentialB
                                                                                        .clientSecret()))))
                                        .andExpect(status().isOk())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .path("accessToken")
                        .asText();
        String humanTokenA =
                mapper.readTree(
                                mockMvc.perform(
                                                post("/auth/human/login")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                HumanLoginRequests.withCaptcha(
                                                                        jdbc,
                                                                        """
            {"identifier":"audit-human-a@example.com","password":"a-strong-password-123"}
            """)))
                                        .andExpect(status().isOk())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .path("accessToken")
                        .asText();
        String humanTokenB =
                mapper.readTree(
                                mockMvc.perform(
                                                post("/auth/human/login")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                HumanLoginRequests.withCaptcha(
                                                                        jdbc,
                                                                        """
            {"identifier":"audit-human-b@example.com","password":"a-strong-password-123"}
            """)))
                                        .andExpect(status().isOk())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .path("accessToken")
                        .asText();
        String adminToken =
                mapper.readTree(
                                mockMvc.perform(
                                                post("/auth/human/login")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                HumanLoginRequests.withCaptcha(
                                                                        jdbc,
                                                                        """
            {"identifier":"audit-admin@example.com","password":"a-strong-password-123"}
            """)))
                                        .andExpect(status().isOk())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .path("accessToken")
                        .asText();
        var dualContext =
                new AuthenticatedContext(
                        credentialA.clientId(),
                        serviceA,
                        humanA.humanIdentityNodeId(),
                        Map.of("appNodeId", appA.toString()));
        var humanAContext =
                new AuthenticatedContext(null, null, humanA.humanIdentityNodeId(), Map.of());
        var humanBContext =
                new AuthenticatedContext(null, null, humanB.humanIdentityNodeId(), Map.of());
        var appBContext =
                new AuthenticatedContext(
                        credentialB.clientId(),
                        serviceB,
                        null,
                        Map.of("appNodeId", appB.toString()));
        OffsetDateTime evaluatedAt = OffsetDateTime.parse("2026-12-11T03:00:00Z");
        audits.append(
                businessNodeId,
                ACTION,
                dualContext,
                "ALLOW",
                "TEST_ALLOW",
                evaluatedAt,
                UUID.randomUUID());
        audits.append(
                businessNodeId,
                ACTION,
                humanAContext,
                "DENY",
                "TEST_DENY",
                evaluatedAt.plusMinutes(1),
                UUID.randomUUID());
        audits.append(
                businessNodeId,
                ACTION,
                humanBContext,
                "ALLOW",
                "TEST_ALLOW",
                evaluatedAt.plusMinutes(2),
                UUID.randomUUID());
        audits.append(
                businessNodeId,
                ACTION,
                appBContext,
                "ALLOW",
                "TEST_ALLOW",
                evaluatedAt.plusMinutes(3),
                UUID.randomUUID());
        JsonNode humanAResult =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header(
                                                        "X-Human-Authorization",
                                                        "Bearer " + humanTokenA)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        """
            {"action":"auth.audit.read-human","input":{"page":0,"size":20}}
            """))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(humanAResult.path("total").asInt()).isEqualTo(2);
        assertThat(humanAResult.path("items")).hasSize(2);
        assertThat(humanAResult.path("items").findValuesAsText("humanNodeId"))
                .containsOnly(humanA.humanIdentityNodeId().toString());
        JsonNode humanBResult =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header(
                                                        "X-Human-Authorization",
                                                        "Bearer " + humanTokenB)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        """
            {"action":"auth.audit.read-human","input":{"page":0,"size":20}}
            """))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(humanBResult.path("total").asInt()).isEqualTo(1);
        JsonNode appAResult =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header("Authorization", "Bearer " + serviceTokenA)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        """
            {"action":"auth.audit.read-app","input":{"page":0,"size":20}}
            """))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(appAResult.path("total").asInt()).isEqualTo(1);
        assertThat(appAResult.path("items").get(0).path("appNodeId").asText())
                .isEqualTo(appA.toString());
        JsonNode appBResult =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header("Authorization", "Bearer " + serviceTokenB)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        """
            {"action":"auth.audit.read-app","input":{"page":0,"size":20}}
            """))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(appBResult.path("total").asInt()).isEqualTo(1);
        JsonNode adminResult =
                mapper.readTree(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header(
                                                        "X-Human-Authorization",
                                                        "Bearer " + adminToken)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        """
            {"action":"auth.audit.read-human","input":{"page":0,"size":20}}
            """))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(adminResult.path("total").asInt()).isEqualTo(4);
        mockMvc.perform(
                        post("/gate/invoke")
                                .header("X-Human-Authorization", "Bearer " + humanTokenA)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
            {"action":"auth.audit.read-human",
             "input":{"page":0,"size":20,"humanNodeId":"00000000-0000-4000-8000-000000000002"}}
            """))
                .andExpect(status().isBadRequest());
        mockMvc.perform(
                        post("/gate/invoke")
                                .header("Authorization", "Bearer " + serviceTokenA)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
            {"action":"auth.audit.read-app",
             "input":{"page":0,"size":20,"appNodeId":"00000000-0000-4000-8000-000000000002"}}
            """))
                .andExpect(status().isBadRequest());
    }

    private AuthenticatedContext adminContext() {
        return new AuthenticatedContext(null, null, administratorHumanNodeId, Map.of());
    }

    private UUID createActiveNode(UUID typeId, String name) {
        var created =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                typeId,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                name,
                                null));
        jdbc.update(
                "UPDATE fw_node SET status='ACTIVE',revision=revision+1 WHERE id=?", created.id());
        return created.id();
    }
}
