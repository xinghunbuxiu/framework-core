package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.auth.internal.service.ServiceCredentialService;
import io.framework.auth.internal.service.ServiceTokenService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.gate.GateRegistry;
import io.framework.testing.HumanLoginRequests;
import io.framework.testing.PostgresTestDatabase;
import java.time.OffsetDateTime;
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

@SpringBootTest(classes = FrameworkCoreApplication.class)
@AutoConfigureMockMvc
class ServiceCredentialPostgresTest {

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("framework_auth");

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

    @Autowired NodeService nodes;

    @Autowired NodeRelationService relations;

    @Autowired PlatformBootstrap bootstrap;

    @Autowired ServiceCredentialService credentials;

    @Autowired io.framework.auth.internal.oauth.OAuthClientService oauthClients;

    @Autowired HumanIdentityService humans;

    @Autowired ServiceTokenService tokens;

    @Autowired GateRegistry gateRegistry;

    @Autowired MockMvc mockMvc;

    @Autowired JdbcTemplate jdbc;

    @Autowired ObjectMapper objectMapper;

    UUID appId;

    UUID instanceId;

    UUID identityId;

    UUID administratorHumanNodeId;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        appId = activeNode(PlatformBootstrap.APP_TYPE_ID, "Auth test APP");
        instanceId = activeNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Auth test Instance");
        identityId =
                activeNode(
                        PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Auth test SERVICE Identity");
        relations.createSystem(
                new NodeRelationDtos.CreateRequest(
                        appId,
                        "SYS.APP_SERVICE_IDENTITY",
                        identityId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        relations.createSystem(
                new NodeRelationDtos.CreateRequest(
                        instanceId,
                        "SYS.INSTANCE_OF_APP",
                        appId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        relations.createSystem(
                new NodeRelationDtos.CreateRequest(
                        instanceId,
                        "SYS.INSTANCE_USES_IDENTITY",
                        identityId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        var administrator =
                humans.create(
                        "Credential Audit Administrator",
                        "credential-audit-admin-" + UUID.randomUUID() + "@example.test",
                        "a-strong-password-123");
        administratorHumanNodeId = administrator.humanIdentityNodeId();
        insertAdministratorMembership(administratorHumanNodeId);
    }

    @Test
    void serviceCredentialProvisioningUsesPlatformAdminGateAndIssuesRevocableServiceToken()
            throws Exception {
        String identifier = "service-admin-" + UUID.randomUUID() + "@example.test";
        var administrator =
                humans.create(
                        "Service Credential Administrator", identifier, "a-strong-password-123");
        JsonNode login =
                objectMapper.readTree(
                        mockMvc.perform(
                                        post("/auth/human/login")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        HumanLoginRequests.withCaptcha(
                                                                jdbc,
                                                                objectMapper.writeValueAsString(
                                                                        Map.of(
                                                                                "identifier",
                                                                                identifier,
                                                                                "password",
                                                                                "a-strong-password-123")))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String humanToken = login.path("accessToken").asText();
        mockMvc.perform(
                        post("/gate/invoke")
                                .header("X-Human-Authorization", "Bearer " + humanToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "action",
                                                        "auth.service-credential.create",
                                                        "input",
                                                        Map.of(
                                                                "instanceNodeId",
                                                                instanceId,
                                                                "identityNodeId",
                                                                identityId)))))
                .andExpect(status().isForbidden());
        assertThatThrownBy(
                        () ->
                                credentials.create(
                                        new AuthenticatedContext(
                                                null,
                                                null,
                                                administrator.humanIdentityNodeId(),
                                                Map.of()),
                                        instanceId,
                                        identityId,
                                        null))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        insertAdministratorMembership(administrator.humanIdentityNodeId());
        JsonNode issued =
                objectMapper.readTree(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header(
                                                        "X-Human-Authorization",
                                                        "Bearer " + humanToken)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "action",
                                                                        "auth.service-credential.create",
                                                                        "input",
                                                                        Map.of(
                                                                                "instanceNodeId",
                                                                                instanceId,
                                                                                "identityNodeId",
                                                                                identityId)))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(issued.path("clientId").asText()).startsWith("fwc_");
        assertThat(issued.path("clientSecret").asText()).startsWith("fws_");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT secret_hash FROM fw_auth_client_credential WHERE id=?",
                                String.class,
                                UUID.fromString(issued.path("id").asText())))
                .isNotEqualTo(issued.path("clientSecret").asText());
        JsonNode serviceToken =
                objectMapper.readTree(
                        mockMvc.perform(
                                        post("/auth/service/token")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "clientId",
                                                                        issued.path("clientId")
                                                                                .asText(),
                                                                        "clientSecret",
                                                                        issued.path("clientSecret")
                                                                                .asText()))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String bearer = "Bearer " + serviceToken.path("accessToken").asText();
        mockMvc.perform(get("/gate/catalog").header("Authorization", bearer))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/gate/invoke")
                                .header("X-Human-Authorization", "Bearer " + humanToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "action",
                                                        "auth.service-credential.revoke",
                                                        "input",
                                                        Map.of(
                                                                "credentialId",
                                                                issued.path("id").asText(),
                                                                "expectedRevision",
                                                                1)))))
                .andExpect(status().isOk());
        mockMvc.perform(get("/gate/catalog").header("Authorization", bearer))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void oauthClientRegistryIsManagedThroughProtectedAuthGateAndSecretsAreOneTime()
            throws Exception {
        String identifier = "oauth-admin-" + UUID.randomUUID() + "@example.test";
        var administrator =
                humans.create("OAuth Client Administrator", identifier, "a-strong-password-123");
        JsonNode login =
                objectMapper.readTree(
                        mockMvc.perform(
                                        post("/auth/human/login")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        HumanLoginRequests.withCaptcha(
                                                                jdbc,
                                                                objectMapper.writeValueAsString(
                                                                        Map.of(
                                                                                "identifier",
                                                                                identifier,
                                                                                "password",
                                                                                "a-strong-password-123")))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String humanToken = login.path("accessToken").asText();
        Map<String, Object> input =
                Map.of(
                        "clientName",
                        "OAuth Test Public Client",
                        "clientType",
                        "PUBLIC",
                        "redirectUris",
                        java.util.List.of("https://client.example.test/callback"),
                        "allowedScopes",
                        java.util.List.of("mcp:tools"),
                        "allowedResources",
                        java.util.List.of("https://test.tryfreetoolbox.com/mcp"));
        mockMvc.perform(
                        post("/gate/invoke")
                                .header("X-Human-Authorization", "Bearer " + humanToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "action",
                                                        "auth.oauth-client.create",
                                                        "input",
                                                        input))))
                .andExpect(status().isForbidden());
        insertAdministratorMembership(administrator.humanIdentityNodeId());
        JsonNode publicClient =
                objectMapper.readTree(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header(
                                                        "X-Human-Authorization",
                                                        "Bearer " + humanToken)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "action",
                                                                        "auth.oauth-client.create",
                                                                        "input",
                                                                        input))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        UUID publicRecordId = UUID.fromString(publicClient.path("id").asText());
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_auth_oauth_client_audit_event
            WHERE client_record_id=? AND operation='CREATE' AND actor_node_id=?
              AND after_status='ACTIVE' AND after_revision=1
            """,
                                Integer.class,
                                publicRecordId,
                                administrator.humanIdentityNodeId()))
                .isEqualTo(1);
        assertThat(publicClient.path("clientId").asText()).startsWith("fwo_");
        assertThat(publicClient.path("clientSecret").isNull()).isTrue();
        assertThat(publicClient.path("tokenEndpointAuthMethod").asText()).isEqualTo("none");
        Map<String, Object> confidentialInput = new java.util.HashMap<>(input);
        confidentialInput.put("clientName", "OAuth Test Confidential Client");
        confidentialInput.put("clientType", "CONFIDENTIAL");
        JsonNode confidential =
                objectMapper.readTree(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header(
                                                        "X-Human-Authorization",
                                                        "Bearer " + humanToken)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "action",
                                                                        "auth.oauth-client.create",
                                                                        "input",
                                                                        confidentialInput))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String firstSecret = confidential.path("clientSecret").asText();
        UUID recordId = UUID.fromString(confidential.path("id").asText());
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_auth_oauth_client_audit_event
            WHERE client_record_id=? AND operation='CREATE' AND actor_node_id=?
              AND after_status='ACTIVE' AND after_revision=1
            """,
                                Integer.class,
                                recordId,
                                administrator.humanIdentityNodeId()))
                .isEqualTo(1);
        assertThat(firstSecret).startsWith("fws_oauth_");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT client_secret_hash FROM fw_auth_oauth_client WHERE id=?",
                                String.class,
                                recordId))
                .isNotEqualTo(firstSecret);
        String originalSecretHash =
                jdbc.queryForObject(
                        """
            SELECT client_secret_hash FROM fw_auth_oauth_client WHERE id=?
            """,
                        String.class,
                        recordId);
        jdbc.execute(
                """
            ALTER TABLE fw_auth_oauth_client_audit_event
            ADD CONSTRAINT ck_test_reject_oauth_client_rotate
            CHECK (operation <> 'ROTATE_SECRET') NOT VALID
            """);
        try {
            assertThatThrownBy(() -> oauthClients.rotateSecret(adminContext(), recordId, 1))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(oauthClients.get(recordId).revision()).isEqualTo(1);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT client_secret_hash FROM fw_auth_oauth_client WHERE id=?
                """,
                                    String.class,
                                    recordId))
                    .isEqualTo(originalSecretHash);
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_oauth_client_audit_event DROP CONSTRAINT ck_test_reject_oauth_client_rotate");
        }
        JsonNode rotated =
                objectMapper.readTree(
                        mockMvc.perform(
                                        post("/gate/invoke")
                                                .header(
                                                        "X-Human-Authorization",
                                                        "Bearer " + humanToken)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                Map.of(
                                                                        "action",
                                                                        "auth.oauth-client.rotate-secret",
                                                                        "input",
                                                                        Map.of(
                                                                                "clientRecordId",
                                                                                recordId,
                                                                                "expectedRevision",
                                                                                1)))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(rotated.path("clientSecret").asText()).isNotEqualTo(firstSecret);
        assertThat(rotated.path("revision").asLong()).isEqualTo(2);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_auth_oauth_client_audit_event
            WHERE client_record_id=? AND operation='ROTATE_SECRET'
              AND actor_node_id=? AND before_revision=1 AND after_revision=2
            """,
                                Integer.class,
                                recordId,
                                administrator.humanIdentityNodeId()))
                .isEqualTo(1);
        mockMvc.perform(
                        post("/gate/invoke")
                                .header("X-Human-Authorization", "Bearer " + humanToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                Map.of(
                                                        "action",
                                                        "auth.oauth-client.revoke",
                                                        "input",
                                                        Map.of(
                                                                "clientRecordId",
                                                                recordId,
                                                                "expectedRevision",
                                                                2)))))
                .andExpect(status().isOk());
        assertThat(oauthClients.get(recordId).status()).isEqualTo("REVOKED");
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_auth_oauth_client_audit_event
            WHERE client_record_id=? AND operation='REVOKE'
              AND actor_node_id=? AND before_status='ACTIVE' AND after_status='REVOKED'
              AND before_revision=2 AND after_revision=3
            """,
                                Integer.class,
                                recordId,
                                administrator.humanIdentityNodeId()))
                .isEqualTo(1);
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

    @Test
    void serviceCredentialCannotCrossBindAnotherAppsInstanceAndIdentity() {
        UUID secondAppId = activeNode(PlatformBootstrap.APP_TYPE_ID, "Second APP");
        UUID secondInstanceId =
                activeNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Second APP Instance");
        UUID secondIdentityId =
                activeNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Second SERVICE Identity");
        relations.createSystem(
                new NodeRelationDtos.CreateRequest(
                        secondAppId,
                        "SYS.APP_SERVICE_IDENTITY",
                        secondIdentityId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        relations.createSystem(
                new NodeRelationDtos.CreateRequest(
                        secondInstanceId,
                        "SYS.INSTANCE_OF_APP",
                        secondAppId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        relations.createSystem(
                new NodeRelationDtos.CreateRequest(
                        secondInstanceId,
                        "SYS.INSTANCE_USES_IDENTITY",
                        secondIdentityId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        assertThatThrownBy(
                        () ->
                                credentials.create(
                                        adminContext(), secondInstanceId, identityId, null))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                credentials.create(
                                        adminContext(), instanceId, secondIdentityId, null))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        var firstCredential = credentials.create(adminContext(), instanceId, identityId, null);
        var secondCredential =
                credentials.create(adminContext(), secondInstanceId, secondIdentityId, null);
        assertThat(
                        credentials
                                .authenticate(
                                        firstCredential.clientId(), firstCredential.clientSecret())
                                .appNodeId())
                .isEqualTo(appId);
        assertThat(
                        credentials
                                .authenticate(
                                        secondCredential.clientId(),
                                        secondCredential.clientSecret())
                                .appNodeId())
                .isEqualTo(secondAppId);
        assertThat(
                        credentials
                                .authenticate(
                                        firstCredential.clientId(), firstCredential.clientSecret())
                                .instanceNodeId())
                .isNotEqualTo(secondInstanceId);
    }

    @Test
    void serviceCredentialLifecycleAuthenticatesRotatesAndRevokes() {
        var issued =
                credentials.create(
                        adminContext(), instanceId, identityId, OffsetDateTime.now().plusHours(1));
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_auth_service_credential_audit_event
            WHERE credential_id=? AND operation='CREATE' AND actor_type='HUMAN'
              AND actor_node_id=? AND after_status='ACTIVE'
            """,
                                Integer.class,
                                issued.id(),
                                administratorHumanNodeId))
                .isEqualTo(1);
        assertThat(issued.clientId()).startsWith("fwc_");
        assertThat(issued.clientSecret()).startsWith("fws_");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT secret_hash FROM fw_auth_client_credential WHERE id=?",
                                String.class,
                                issued.id()))
                .isNotEqualTo(issued.clientSecret());
        var principal = credentials.authenticate(issued.clientId(), issued.clientSecret());
        assertThat(principal.appNodeId()).isEqualTo(appId);
        assertThat(principal.instanceNodeId()).isEqualTo(instanceId);
        assertThat(principal.identityNodeId()).isEqualTo(identityId);
        assertThatThrownBy(() -> credentials.authenticate(issued.clientId(), "wrong-secret"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        var suspended = credentials.suspend(adminContext(), issued.id(), issued.revision());
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_auth_service_credential_audit_event
            WHERE credential_id=? AND operation='SUSPEND'
              AND before_status='ACTIVE' AND after_status='SUSPENDED'
            """,
                                Integer.class,
                                issued.id()))
                .isEqualTo(1);
        assertThat(suspended.status()).isEqualTo("SUSPENDED");
        assertThatThrownBy(() -> credentials.authenticate(issued.clientId(), issued.clientSecret()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        var resumed = credentials.resume(adminContext(), issued.id(), suspended.revision());
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_auth_service_credential_audit_event
            WHERE credential_id=? AND operation='RESUME'
              AND before_status='SUSPENDED' AND after_status='ACTIVE'
            """,
                                Integer.class,
                                issued.id()))
                .isEqualTo(1);
        assertThat(resumed.status()).isEqualTo("ACTIVE");
        var rotated = credentials.rotate(adminContext(), issued.id(), resumed.revision());
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT related_credential_id FROM fw_auth_service_credential_audit_event
            WHERE credential_id=? AND operation='ROTATE'
            """,
                                UUID.class,
                                issued.id()))
                .isEqualTo(rotated.id());
        assertThat(rotated.id()).isNotEqualTo(issued.id());
        assertThat(credentials.get(issued.id()).status()).isEqualTo("REVOKED");
        assertThatThrownBy(() -> credentials.authenticate(issued.clientId(), issued.clientSecret()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(credentials.authenticate(rotated.clientId(), rotated.clientSecret()).appNodeId())
                .isEqualTo(appId);
        var revoked = credentials.revoke(adminContext(), rotated.id(), rotated.revision());
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_auth_service_credential_audit_event
            WHERE credential_id=? AND operation='REVOKE'
              AND before_status='ACTIVE' AND after_status='REVOKED'
            """,
                                Integer.class,
                                rotated.id()))
                .isEqualTo(1);
        assertThat(revoked.status()).isEqualTo("REVOKED");
        assertThatThrownBy(
                        () -> credentials.authenticate(rotated.clientId(), rotated.clientSecret()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void credentialStateRollsBackWhenLifecycleAuditCannotBeWritten() {
        var issued = credentials.create(adminContext(), instanceId, identityId, null);
        jdbc.execute(
                """
            ALTER TABLE fw_auth_service_credential_audit_event
            ADD CONSTRAINT ck_test_reject_service_credential_suspend
            CHECK (reason_code <> 'ADMIN_SUSPENDED') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    credentials.suspend(
                                            adminContext(), issued.id(), issued.revision()))
                    .isInstanceOf(RuntimeException.class);
            assertThat(credentials.get(issued.id()).status()).isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT count(*) FROM fw_auth_service_credential_audit_event
                WHERE credential_id=? AND operation='SUSPEND'
                """,
                                    Integer.class,
                                    issued.id()))
                    .isZero();
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_service_credential_audit_event DROP CONSTRAINT ck_test_reject_service_credential_suspend");
        }
    }

    @Test
    void credentialCannotAuthenticateWhenSystemRelationChainIsBroken() {
        var issued = credentials.create(adminContext(), instanceId, identityId, null);
        var identityRelation =
                relations
                        .list(instanceId, identityId, "SYS.INSTANCE_USES_IDENTITY", "ACTIVE", 0, 10)
                        .items()
                        .get(0);
        relations.revoke(identityRelation.id(), identityRelation.revision());
        assertThatThrownBy(() -> credentials.authenticate(issued.clientId(), issued.clientSecret()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void expiredCredentialIsReleasedBeforeIssuingReplacement() {
        var issued =
                credentials.create(
                        adminContext(), instanceId, identityId, OffsetDateTime.now().plusHours(1));
        jdbc.update(
                """
            UPDATE fw_auth_client_credential
            SET expires_at=CURRENT_TIMESTAMP - INTERVAL '1 second'
            WHERE id=?
            """,
                issued.id());
        assertThatThrownBy(() -> credentials.authenticate(issued.clientId(), issued.clientSecret()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        var replacement = credentials.create(adminContext(), instanceId, identityId, null);
        assertThat(replacement.id()).isNotEqualTo(issued.id());
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_auth_service_credential_audit_event
            WHERE credential_id=? AND operation='EXPIRE' AND actor_type='SYSTEM'
              AND actor_system_code='SERVICE_CREDENTIAL_EXPIRY'
            """,
                                Integer.class,
                                issued.id()))
                .isEqualTo(1);
        assertThat(credentials.get(issued.id()).status()).isEqualTo("EXPIRED");
    }

    @Test
    void expiredCredentialCannotRotateAndScheduledExpiryOwnsStateTransition() {
        var issued =
                credentials.create(
                        adminContext(), instanceId, identityId, OffsetDateTime.now().plusHours(1));
        jdbc.update(
                """
            UPDATE fw_auth_client_credential
            SET expires_at=CURRENT_TIMESTAMP - INTERVAL '1 second'
            WHERE id=?
            """,
                issued.id());
        assertThatThrownBy(() -> credentials.rotate(adminContext(), issued.id(), issued.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        // The failed rotate transaction must not attempt an update and then roll it back.
        // Expiration state is maintained by the dedicated scheduled cleanup operation.
        assertThat(credentials.get(issued.id()).status()).isEqualTo("ACTIVE");
        assertThat(credentials.expireDue()).isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_auth_service_credential_audit_event
            WHERE credential_id=? AND operation='EXPIRE' AND actor_type='SYSTEM'
              AND actor_system_code='SERVICE_CREDENTIAL_EXPIRY'
            """,
                                Integer.class,
                                issued.id()))
                .isEqualTo(1);
        assertThat(credentials.get(issued.id()).status()).isEqualTo("EXPIRED");
    }

    @Test
    void serviceAccessTokenIsSignedAndOnlineRevocationIsImmediate() throws Exception {
        var issued =
                credentials.create(
                        adminContext(), instanceId, identityId, OffsetDateTime.now().plusHours(1));
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        assertThat(access.tokenType()).isEqualTo("Bearer");
        assertThat(access.expiresIn()).isEqualTo(300);
        String payload = access.accessToken().split("\\.", -1)[1];
        assertThat(
                        objectMapper
                                .readTree(java.util.Base64.getUrlDecoder().decode(payload))
                                .path("aud")
                                .asText())
                .isEqualTo("https://framework.example.test/gate");
        var context = tokens.validate(access.accessToken());
        assertThat(context.serviceNodeId()).isEqualTo(identityId);
        assertThat(context.attributes()).containsEntry("appNodeId", appId.toString());
        String tampered =
                access.accessToken().substring(0, access.accessToken().length() - 1) + "x";
        assertThatThrownBy(() -> tokens.validate(tampered))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        credentials.revoke(adminContext(), issued.id(), issued.revision());
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void serviceAccessTokenIsInvalidatedWhenCredentialIsSuspended() {
        var issued = credentials.create(adminContext(), instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        credentials.suspend(adminContext(), issued.id(), issued.revision());
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void serviceAccessTokenIsInvalidatedWhenSystemRelationIsRevoked() {
        var issued = credentials.create(adminContext(), instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        var relation =
                relations
                        .list(instanceId, identityId, "SYS.INSTANCE_USES_IDENTITY", "ACTIVE", 0, 10)
                        .items()
                        .get(0);
        relations.revoke(relation.id(), relation.revision());
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void serviceAccessTokenIsInvalidatedWhenPrincipalRevisionChanges() {
        var issued = credentials.create(adminContext(), instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        jdbc.update("UPDATE fw_node SET revision=revision+1 WHERE id=?", appId);
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void serviceTokenIsInvalidatedWhenInstanceOwnerBecomesInactive() {
        UUID ownerId = activeNode(PlatformBootstrap.APP_TYPE_ID, "Alternate Owner");
        jdbc.update("UPDATE fw_node SET owner_node_id=? WHERE id=?", ownerId, instanceId);
        var issued = credentials.create(adminContext(), instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        jdbc.update("UPDATE fw_node SET status='DISABLED',revision=revision+1 WHERE id=?", ownerId);
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void serviceTokenIsInvalidatedWhenInstanceParentBecomesInactive() {
        UUID parentId = activeNode(PlatformBootstrap.APP_TYPE_ID, "Alternate Parent");
        jdbc.update("UPDATE fw_node SET parent_node_id=? WHERE id=?", parentId, instanceId);
        var issued = credentials.create(adminContext(), instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        jdbc.update(
                "UPDATE fw_node SET status='DISABLED',revision=revision+1 WHERE id=?", parentId);
        assertThatThrownBy(() -> tokens.validate(access.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void httpGateAuthenticatesBearerAndDispatchesToRegisteredNode() throws Exception {
        var issued = credentials.create(adminContext(), instanceId, identityId, null);
        var access = tokens.issue(issued.clientId(), issued.clientSecret());
        String action = "test.service.echo";
        var inputSchema =
                objectMapper.readTree(
                        """
            {"type":"object","additionalProperties":false,
             "properties":{"payload":{"type":"string"}},"required":["payload"]}
            """);
        var outputSchema =
                objectMapper.readTree(
                        """
            {"type":"object","additionalProperties":false,
             "properties":{"serviceIdentity":{"type":"string"}},"required":["serviceIdentity"]}
            """);
        var entry =
                new NodeManifest.Entry(
                        action,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        inputSchema,
                        outputSchema);
        gateRegistry.register(
                new NodeManifest("1", identityId, "SYS.SERVICE_IDENTITY", java.util.List.of(entry)),
                java.util.Map.of(
                        action,
                        (input, context) ->
                                objectMapper
                                        .createObjectNode()
                                        .put(
                                                "serviceIdentity",
                                                context.serviceNodeId().toString())));
        try {
            mockMvc.perform(
                            post("/gate/invoke")
                                    .header("Authorization", "Bearer " + access.accessToken())
                                    .contentType(
                                            org.springframework.http.MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                {"action":"test.service.echo","input":{"payload":"hello"}}
                """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.serviceIdentity").value(identityId.toString()));
            mockMvc.perform(
                            post("/gate/invoke")
                                    .contentType(
                                            org.springframework.http.MediaType.APPLICATION_JSON)
                                    .content(
                                            objectMapper.writeValueAsString(
                                                    java.util.Map.of(
                                                            "action",
                                                            action,
                                                            "input",
                                                            java.util.Map.of("payload", "hello")))))
                    .andExpect(status().isUnauthorized());
        } finally {
            gateRegistry.unregister(identityId);
        }
    }

    private AuthenticatedContext adminContext() {
        return new AuthenticatedContext(null, null, administratorHumanNodeId, Map.of());
    }

    private UUID activeNode(UUID typeId, String name) {
        var created =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                typeId,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                name,
                                null));
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", created.id());
        return created.id();
    }
}
