package io.framework.core.authorization.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(classes = FrameworkCoreApplication.class)
@AutoConfigureMockMvc
class AuthorizationDecisionAuditRepositoryPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_authz_audit_read");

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
    @Autowired AuthorizationDecisionAuditRepository audits;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM fw_app_action_request_review");
        jdbc.update("DELETE FROM fw_authz_decision_event");
        jdbc.update("DELETE FROM fw_node_relation_audit_event");
        jdbc.update("DELETE FROM fw_node_relation");
        jdbc.update("DELETE FROM fw_auth_oauth_grant_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_session_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_refresh_token_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_refresh_token");
        jdbc.update("DELETE FROM fw_auth_human_session");
        jdbc.update("DELETE FROM fw_auth_human_credential_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_credential");
        jdbc.update(
                "DELETE FROM fw_platform_role_catalog_entry WHERE role_key='platform-developer'");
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
    }

    @Test
    void readerPredicatesAreAppliedBeforePaginationAndDualPrincipalEventMatchesBothOwners() {
        UUID humanA = activeNode(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID, "Human A");
        UUID humanB = activeNode(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID, "Human B");
        UUID appA = activeNode(PlatformBootstrap.APP_TYPE_ID, "App A");
        UUID appB = activeNode(PlatformBootstrap.APP_TYPE_ID, "App B");
        UUID serviceA = activeNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Service A");
        UUID serviceB = activeNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Service B");
        UUID target = PlatformBootstrap.AUTH_NODE_ID;

        OffsetDateTime t1 = OffsetDateTime.parse("2026-12-11T00:01:00Z");
        OffsetDateTime t2 = OffsetDateTime.parse("2026-12-11T00:02:00Z");
        OffsetDateTime t3 = OffsetDateTime.parse("2026-12-11T00:03:00Z");
        OffsetDateTime t4 = OffsetDateTime.parse("2026-12-11T00:04:00Z");
        UUID dualCorrelation = UUID.randomUUID();

        audits.append(
                target,
                "auth.audit.test",
                humanContext(humanA),
                "ALLOW",
                "TEST_ALLOW",
                t1,
                UUID.randomUUID());
        audits.append(
                target,
                "auth.audit.test",
                dualContext(humanA, appA, serviceA),
                "DENY",
                "TEST_DENY",
                t2,
                dualCorrelation);
        audits.append(
                target,
                "auth.audit.test",
                humanContext(humanB),
                "ALLOW",
                "TEST_ALLOW",
                t3,
                UUID.randomUUID());
        audits.append(
                target,
                "auth.audit.test",
                appContext(appB, serviceB),
                "ALLOW",
                "TEST_ALLOW",
                t4,
                UUID.randomUUID());

        var humanPage =
                audits.findForHuman(
                        humanA, AuthorizationDecisionAuditRepository.AuditFilter.none(), 0, 1);
        assertThat(humanPage.total()).isEqualTo(2);
        assertThat(humanPage.items()).hasSize(1);
        assertThat(humanPage.items().get(0).evaluatedAt()).isEqualTo(t2);
        assertThat(humanPage.items().get(0).appNodeId()).isEqualTo(appA);
        assertThat(humanPage.items().get(0).humanNodeId()).isEqualTo(humanA);

        var humanSecondPage =
                audits.findForHuman(
                        humanA, AuthorizationDecisionAuditRepository.AuditFilter.none(), 1, 1);
        assertThat(humanSecondPage.total()).isEqualTo(2);
        assertThat(humanSecondPage.items()).hasSize(1);
        assertThat(humanSecondPage.items().get(0).evaluatedAt()).isEqualTo(t1);

        var appPage =
                audits.findForApp(
                        appA, AuthorizationDecisionAuditRepository.AuditFilter.none(), 0, 1);
        assertThat(appPage.total()).isEqualTo(1);
        assertThat(appPage.items()).hasSize(1);
        assertThat(appPage.items().get(0).correlationId()).isEqualTo(dualCorrelation);

        assertThat(
                        audits.findForHuman(
                                        humanB,
                                        AuthorizationDecisionAuditRepository.AuditFilter.none(),
                                        0,
                                        10)
                                .total())
                .isEqualTo(1);
        assertThat(
                        audits.findForApp(
                                        appB,
                                        AuthorizationDecisionAuditRepository.AuditFilter.none(),
                                        0,
                                        10)
                                .total())
                .isEqualTo(1);
        assertThat(
                        audits.findForHuman(
                                        UUID.randomUUID(),
                                        AuthorizationDecisionAuditRepository.AuditFilter.none(),
                                        0,
                                        10)
                                .total())
                .isZero();
    }

    @Test
    void platformQueryAndOptionalFiltersReturnOnlyMatchingRows() {
        UUID human = activeNode(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID, "Filter Human");
        UUID app = activeNode(PlatformBootstrap.APP_TYPE_ID, "Filter App");
        UUID service = activeNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Filter Service");
        UUID targetA = PlatformBootstrap.AUTH_NODE_ID;
        UUID targetB = PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID;
        UUID correlation = UUID.randomUUID();
        OffsetDateTime from = OffsetDateTime.parse("2026-12-11T01:00:00Z");
        OffsetDateTime until = OffsetDateTime.parse("2026-12-11T02:00:00Z");

        audits.append(
                targetA,
                "auth.audit.filtered",
                humanContext(human),
                "ALLOW",
                "TEST_ALLOW",
                from.plusMinutes(10),
                correlation);
        audits.append(
                targetB,
                "auth.audit.other",
                appContext(app, service),
                "DENY",
                "TEST_DENY",
                from.plusMinutes(20),
                UUID.randomUUID());

        var all =
                audits.findAllForPlatformAdministrator(
                        AuthorizationDecisionAuditRepository.AuditFilter.none(), 0, 10);
        assertThat(all.total()).isEqualTo(2);

        var filtered =
                audits.findAllForPlatformAdministrator(
                        new AuthorizationDecisionAuditRepository.AuditFilter(
                                targetA,
                                "auth.audit.filtered",
                                "ALLOW",
                                "TEST_ALLOW",
                                from,
                                until,
                                correlation),
                        0,
                        10);
        assertThat(filtered.total()).isEqualTo(1);
        assertThat(filtered.items()).hasSize(1);
        assertThat(filtered.items().get(0).correlationId()).isEqualTo(correlation);

        var beyondRange =
                audits.findAllForPlatformAdministrator(
                        new AuthorizationDecisionAuditRepository.AuditFilter(
                                null, null, null, null, until, null, null),
                        0,
                        10);
        assertThat(beyondRange.total()).isZero();
    }

    @Test
    void rejectsMissingReaderIdentityAndInvalidPaginationOrFilters() {
        var empty = AuthorizationDecisionAuditRepository.AuditFilter.none();
        assertThatThrownBy(() -> audits.findForHuman(null, empty, 0, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> audits.findForApp(null, empty, 0, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                audits.findForHuman(
                                        PlatformBootstrap.PLATFORM_NODE_ID, empty, -1, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                audits.findForHuman(
                                        PlatformBootstrap.PLATFORM_NODE_ID, empty, 0, 101))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new AuthorizationDecisionAuditRepository.AuditFilter(
                                        null, null, "PERMIT", null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new AuthorizationDecisionAuditRepository.AuditFilter(
                                        null,
                                        null,
                                        null,
                                        null,
                                        OffsetDateTime.parse("2026-12-11T02:00:00Z"),
                                        OffsetDateTime.parse("2026-12-11T01:00:00Z"),
                                        null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private UUID activeNode(UUID typeId, String name) {
        com.fasterxml.jackson.databind.JsonNode attrs = null;
        if (PlatformBootstrap.APP_TYPE_ID.equals(typeId)) {
            attrs =
                    new com.fasterxml.jackson.databind.ObjectMapper()
                            .createObjectNode()
                            .put(
                                    "appCode",
                                    "test."
                                            + name.toLowerCase()
                                                    .replaceAll("[^a-z0-9]+", ".")
                                                    .replaceAll("^\\.|\\.$", ""));
        }
        var pending =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                typeId,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                name,
                                null,
                                attrs));
        return nodes.activatePending(pending.id(), pending.revision()).id();
    }

    private AuthenticatedContext humanContext(UUID humanNodeId) {
        return new AuthenticatedContext(null, null, humanNodeId, Map.of());
    }

    private AuthenticatedContext appContext(UUID appNodeId, UUID serviceNodeId) {
        return new AuthenticatedContext(
                "client", serviceNodeId, null, Map.of("appNodeId", appNodeId.toString()));
    }

    private AuthenticatedContext dualContext(UUID humanNodeId, UUID appNodeId, UUID serviceNodeId) {
        return new AuthenticatedContext(
                "client", serviceNodeId, humanNodeId, Map.of("appNodeId", appNodeId.toString()));
    }
}
