package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.authorization.FrameworkActionAuthorization;
import io.framework.core.gate.GateRegistry;
import io.framework.testing.PostgresTestDatabase;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(classes = FrameworkCoreApplication.class)
@Import({
    io.framework.core.authorization.TestAppManifestResolverConfiguration.class,
    NodeCrudPostgresTest.ClockTestConfiguration.class
})
class NodeCrudPostgresTest {
    private static final UUID PLATFORM_TYPE =
            UUID.fromString("00000000-0000-4000-8000-000000000001");

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("framework");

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

    @Autowired io.framework.api.security.AuthenticationProvisioning authenticationProvisioning;
    @Autowired SystemNodeRegistrar systemNodes;
    @Autowired NodeService service;
    @Autowired AppRegistryService appRegistryService;
    @Autowired io.framework.auth.internal.human.HumanIdentityService humanIdentityService;
    @Autowired FrameworkActionAuthorization frameworkActionAuthorization;
    @Autowired NodeAttrService nodeAttrService;
    @Autowired NodeRelationService nodeRelationService;
    @Autowired io.framework.core.authorization.role.AuthRoleService authRoleService;
    @Autowired GateRegistry gateRegistry;
    @Autowired NodeRelationExpiryScheduler relationExpiryScheduler;
    @Autowired NodeTypeService nodeTypeService;
    @Autowired PlatformBootstrap platformBootstrap;
    @Autowired PlatformRoleCatalogRegistrar platformRoleCatalogRegistrar;
    @Autowired PlatformRoleCatalogRepository platformRoleCatalogRepository;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.jooq.DSLContext dsl;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired TestClock clock;
    UUID rootId;
    UUID typeId;

    @BeforeEach
    void seed() {
        clock.set(Instant.parse("2026-12-09T12:00:00Z"));
        rootId = PlatformBootstrap.PLATFORM_NODE_ID;
        jdbc.update(
                """
            UPDATE fw_platform_bootstrap_state
            SET status='PENDING', human_node_id=NULL, completed_at=NULL
            WHERE state_key='INITIAL_ADMINISTRATOR'
            """);
        jdbc.update("DELETE FROM fw_authz_decision_event");
        jdbc.update("DELETE FROM fw_node_relation_audit_event");
        jdbc.update("DELETE FROM fw_node_relation");
        jdbc.update("DELETE FROM fw_platform_role_catalog_entry");
        jdbc.update("DELETE FROM fw_auth_human_credential_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_credential");
        jdbc.update("DELETE FROM fw_node_attr WHERE node_id <> ?", rootId);
        jdbc.update("DELETE FROM fw_node WHERE id <> ?", rootId);
        jdbc.update("DELETE FROM fw_node_type WHERE id <> ?", PLATFORM_TYPE);
        platformBootstrap.initialize();
        systemNodes
                .administrativeActionIds()
                .forEach(nodeRelationService::ensurePlatformAdministratorActionGrant);
        typeId = UUID.randomUUID();
        jdbc.update(
                """
            INSERT INTO fw_node_type(id,namespace,code,name,registered_by_node_id)
            VALUES (?, 'APP.demo', 'RESOURCE', 'Resource', ?)
            """,
                typeId,
                rootId);
    }

    @TestConfiguration
    static class ClockTestConfiguration {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock(Instant.parse("2026-12-09T12:00:00Z"), ZoneId.of("UTC"));
        }
    }

    static final class TestClock extends Clock {
        private final AtomicReference<Instant> current;
        private final ZoneId zone;

        TestClock(Instant initial, ZoneId zone) {
            this.current = new AtomicReference<>(initial);
            this.zone = zone;
        }

        void set(Instant instant) {
            current.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new TestClock(current.get(), zone);
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    @Test
    void appRegistrationAtomicallyCreatesThreeActiveNodesAndTheirSystemRelations() {
        var registration =
                appRegistryService.register(
                        "integration.test.app",
                        "Integration Test App",
                        "Integration Test Instance",
                        "Integration Test Service",
                        "test app");
        assertThat(registration.appCode()).isEqualTo("integration.test.app");

        var app = service.get(registration.appNodeId());
        var instance = service.get(registration.instanceNodeId());
        var identity = service.get(registration.identityNodeId());

        assertThat(app.typeId()).isEqualTo(PlatformBootstrap.APP_TYPE_ID);
        assertThat(instance.typeId()).isEqualTo(PlatformBootstrap.APP_INSTANCE_TYPE_ID);
        assertThat(identity.typeId()).isEqualTo(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID);
        assertThat(app.status()).isEqualTo("ACTIVE");
        assertThat(instance.status()).isEqualTo("ACTIVE");
        assertThat(identity.status()).isEqualTo("ACTIVE");
        assertThat(instance.ownerNodeId()).isEqualTo(app.id());
        assertThat(instance.parentNodeId()).isEqualTo(app.id());
        assertThat(identity.ownerNodeId()).isEqualTo(app.id());
        assertThat(identity.parentNodeId()).isEqualTo(app.id());

        assertThat(
                        nodeRelationService
                                .list(
                                        app.id(),
                                        identity.id(),
                                        "SYS.APP_SERVICE_IDENTITY",
                                        "ACTIVE",
                                        0,
                                        10)
                                .total())
                .isEqualTo(1);
        assertThat(
                        nodeRelationService
                                .list(
                                        instance.id(),
                                        app.id(),
                                        "SYS.INSTANCE_OF_APP",
                                        "ACTIVE",
                                        0,
                                        10)
                                .total())
                .isEqualTo(1);
        assertThat(
                        nodeRelationService
                                .list(
                                        instance.id(),
                                        identity.id(),
                                        "SYS.INSTANCE_USES_IDENTITY",
                                        "ACTIVE",
                                        0,
                                        10)
                                .total())
                .isEqualTo(1);
        assertThat(registration.relationIds()).hasSize(3);
        assertThat(appRegistryService.list(0, 20).items())
                .extracting(NodeDtos.NodeView::id)
                .contains(app.id());
    }

    @Test
    void createReadUpdateListAndTombstone() {
        var created =
                service.create(
                        new NodeDtos.CreateRequest(typeId, rootId, rootId, "Alpha", "first"));
        assertThat(created.status()).isEqualTo("PENDING");
        assertThat(service.get(created.id()).name()).isEqualTo("Alpha");
        var updated =
                service.update(
                        created.id(),
                        new NodeDtos.UpdateRequest("Beta", "changed", created.revision()));
        assertThat(updated.name()).isEqualTo("Beta");
        assertThat(updated.revision()).isEqualTo(created.revision() + 1);
        assertThat(service.list(rootId, typeId, null, 0, 20).total()).isEqualTo(1);
        service.delete(updated.id(), updated.revision());
        assertThat(service.list(rootId, typeId, null, 0, 20).total()).isZero();
    }

    @Test
    void authGateActionsAreRegisteredAndExplicitlyGrantedToPlatformAdministrator() {
        for (String action :
                java.util.stream.Stream.concat(
                                java.util.stream.Stream.of("auth.app-action-request.submit"),
                                systemNodes.administrativeActionIds().stream())
                        .toList()) {
            var entry = gateRegistry.find(action);
            assertThat(entry).isNotNull();
            assertThat(entry.nodeId()).isEqualTo(PlatformBootstrap.AUTH_NODE_ID);
        }
        Integer grants =
                jdbc.queryForObject(
                        """
            SELECT count(*) FROM fw_node_relation
            WHERE source_node_id=? AND target_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
              AND declared_by_node_id=? AND status='ACTIVE'
            """,
                        Integer.class,
                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                        PlatformBootstrap.AUTH_NODE_ID,
                        PlatformBootstrap.PLATFORM_NODE_ID);
        assertThat(grants).isEqualTo(systemNodes.administrativeActionIds().size());
    }

    @Test
    void reservedPlatformAdministratorAuthGrantsCannotBeRevokedOrSilentlyRecreated() {
        UUID grantId =
                jdbc.queryForObject(
                        """
            SELECT id FROM fw_node_relation
            WHERE source_node_id=? AND target_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
              AND attributes->>'actionId'='auth.app-action-request.review'
              AND status='ACTIVE'
            """,
                        UUID.class,
                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                        PlatformBootstrap.AUTH_NODE_ID);
        var pendingHuman =
                service.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                rootId,
                                rootId,
                                "Grant mutation actor",
                                null));
        var human = service.activatePending(pendingHuman.id(), pendingHuman.revision());

        assertThatThrownBy(
                        () ->
                                nodeRelationService.revokeHumanRoleActionGrant(
                                        grantId, 1, human.id()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining(
                        "Reserved Platform Administrator Auth grants cannot be revoked");

        jdbc.update(
                "UPDATE fw_node_relation SET status='REVOKED',revision=revision+1 WHERE id=?",
                grantId);
        assertThatThrownBy(
                        () ->
                                nodeRelationService.ensurePlatformAdministratorActionGrant(
                                        "auth.app-action-request.review"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is not effective");
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_node_relation
            WHERE source_node_id=? AND target_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
              AND attributes->>'actionId'='auth.app-action-request.review'
            """,
                                Integer.class,
                                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                                PlatformBootstrap.AUTH_NODE_ID))
                .isEqualTo(1);
    }

    @Test
    void oneShotProvisionerCreatesHumanCredentialAndAdministratorMembershipTogether() {
        String identifier = "initial-admin-" + UUID.randomUUID() + "@example.test";
        String password = "one-time-test-password-2026";

        InitialPlatformAdministratorProvisioner provisioner =
                new InitialPlatformAdministratorProvisioner(
                        dsl,
                        clock,
                        authenticationProvisioning,
                        nodeRelationService,
                        objectMapper,
                        "Initial Platform Administrator",
                        identifier,
                        password);
        new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> provisioner.provisionAfterPlatformBootstrap());

        var principal = humanIdentityService.authenticatePassword(identifier, password);
        assertThat(principal.humanIdentityNodeId()).isNotNull();
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_node_relation
            WHERE source_node_id=? AND target_node_id=?
              AND relation_type='AUTH.MEMBER_OF'
              AND declared_by_node_id=? AND status='ACTIVE'
            """,
                                Integer.class,
                                principal.humanIdentityNodeId(),
                                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_auth_human_credential
            WHERE human_identity_node_id=? AND normalized_identifier=lower(?)
              AND status='ACTIVE'
            """,
                                Integer.class,
                                principal.humanIdentityNodeId(),
                                identifier))
                .isEqualTo(1);
    }

    @Test
    void nodeServiceOwnsPendingToActiveLifecycleTransition() {
        NodeDtos.NodeView pending =
                service.create(
                        new NodeDtos.CreateRequest(
                                typeId, rootId, rootId, "Pending lifecycle node", null));
        assertThat(pending.status()).isEqualTo("PENDING");

        NodeDtos.NodeView active = service.activatePending(pending.id(), pending.revision());

        assertThat(active.status()).isEqualTo("ACTIVE");
        assertThat(active.revision()).isEqualTo(pending.revision() + 1);
        assertThatThrownBy(() -> service.activatePending(active.id(), active.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Only pending Nodes can be activated");
    }

    @Test
    void frameworkAuthNodeIsReservedFromOrdinaryLifecycleMutation() {
        var authNode = service.get(PlatformBootstrap.AUTH_NODE_ID);
        assertThat(authNode.typeId()).isEqualTo(PlatformBootstrap.AUTH_TYPE_ID);
        assertThat(authNode.status()).isEqualTo("ACTIVE");
        assertThatThrownBy(
                        () ->
                                service.update(
                                        authNode.id(),
                                        new NodeDtos.UpdateRequest(
                                                "Changed Auth Node", null, authNode.revision())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Framework Authorization Node cannot be updated");
        assertThatThrownBy(() -> service.delete(authNode.id(), authNode.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Framework Authorization Node cannot be deleted");
        assertThatThrownBy(() -> service.archive(authNode.id(), authNode.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Framework Authorization Node cannot be archived");
    }

    @Test
    void frameworkPluginAdministrationNodeIsReservedFromOrdinaryLifecycleMutation() {
        var pluginNode = service.get(PlatformBootstrap.PLUGIN_NODE_ID);
        assertThat(pluginNode.typeId()).isEqualTo(PlatformBootstrap.PLUGIN_TYPE_ID);
        assertThat(pluginNode.status()).isEqualTo("ACTIVE");
        assertThatThrownBy(
                        () ->
                                service.update(
                                        pluginNode.id(),
                                        new NodeDtos.UpdateRequest(
                                                "Changed Plugin Node",
                                                null,
                                                pluginNode.revision())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Framework Plugin Administration Node cannot be updated");
        assertThatThrownBy(() -> service.delete(pluginNode.id(), pluginNode.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Framework Plugin Administration Node cannot be deleted");
        assertThatThrownBy(() -> service.archive(pluginNode.id(), pluginNode.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Framework Plugin Administration Node cannot be archived");
    }

    @Test
    void reviewedPlatformRoleCatalogCreatesStableReservedNodesWithoutImplicitGrants() {
        UUID developerId =
                platformRoleCatalogRepository
                        .findByKey("platform-developer")
                        .orElseThrow()
                        .roleNodeId();
        var administrator = service.get(PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        var developer = service.get(developerId);

        assertThat(administrator.name()).isEqualTo("Platform Administrator");
        assertThat(developer.name()).isEqualTo("Developer");
        assertThat(developer.typeId()).isEqualTo(PlatformBootstrap.AUTH_ROLE_TYPE_ID);
        assertThat(developer.status()).isEqualTo("ACTIVE");
        assertThat(platformRoleCatalogRepository.findByKey("platform-administrator")).isPresent();
        assertThat(platformRoleCatalogRepository.findByKey("platform-developer")).isPresent();
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_node_relation
            WHERE source_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
            """,
                                Integer.class,
                                developerId))
                .isZero();

        int administratorGrantCount =
                jdbc.queryForObject(
                        """
            SELECT count(*) FROM fw_node_relation
            WHERE source_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
            """,
                        Integer.class,
                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);

        platformBootstrap.initialize();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM fw_node WHERE id=?",
                                Integer.class,
                                developerId))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_node_relation
            WHERE source_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
            """,
                                Integer.class,
                                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID))
                .isEqualTo(administratorGrantCount);

        assertThatThrownBy(
                        () ->
                                service.update(
                                        developerId,
                                        new NodeDtos.UpdateRequest(
                                                "Renamed Developer", null, developer.revision())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Catalog-managed platform role Node");
        assertThatThrownBy(() -> service.archive(developerId, developer.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Catalog-managed platform role Node");
        assertThatThrownBy(() -> service.delete(developerId, developer.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Catalog-managed platform role Node");
    }

    @Test
    void platformRoleCatalogAdoptsOnlyExactLegacyAdministratorAndPreservesItsGrants() {
        int grantsBefore =
                jdbc.queryForObject(
                        """
            SELECT count(*) FROM fw_node_relation
            WHERE source_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
            """,
                        Integer.class,
                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        jdbc.update(
                "DELETE FROM fw_platform_role_catalog_entry WHERE role_key='platform-administrator'");

        platformBootstrap.initialize();

        assertThat(platformRoleCatalogRepository.findByKey("platform-administrator")).isPresent();
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_node_relation
            WHERE source_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
            """,
                                Integer.class,
                                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID))
                .isEqualTo(grantsBefore);
    }

    @Test
    void platformRoleCatalogRejectsPersistedVersionDrift() {
        jdbc.update(
                """
            UPDATE fw_platform_role_catalog_entry SET catalog_version=2
            WHERE role_key='platform-developer'
            """);
        assertThatThrownBy(platformBootstrap::initialize)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("catalog version differs");
    }

    @Test
    void platformRoleCatalogRejectsNodeMetadataDriftWithoutOverwritingIt() {
        UUID developerId = UUID.fromString("00000000-0000-4000-8000-00000000000b");
        jdbc.update("UPDATE fw_node SET name='Modified outside catalog' WHERE id=?", developerId);

        assertThatThrownBy(platformBootstrap::initialize)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("conflicts with its reviewed catalog declaration");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT name FROM fw_node WHERE id=?", String.class, developerId))
                .isEqualTo("Modified outside catalog");
    }

    @Test
    void configuredBootstrapAdministratorIsEnrolledOnceAndCanCreateRoles() {
        var human =
                service.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                rootId,
                                rootId,
                                "Initial administrator",
                                null));
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", human.id());

        var configuredBootstrap =
                new PlatformBootstrap(
                        dsl,
                        nodeRelationService,
                        objectMapper,
                        platformRoleCatalogRegistrar,
                        human.id().toString());
        configuredBootstrap.initialize();
        assertThatThrownBy(configuredBootstrap::initialize)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already completed");

        Integer memberships =
                jdbc.queryForObject(
                        """
            SELECT count(*) FROM fw_node_relation
            WHERE source_node_id=? AND target_node_id=?
              AND relation_type='AUTH.MEMBER_OF' AND declared_by_node_id=?
              AND status='ACTIVE'
            """,
                        Integer.class,
                        human.id(),
                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                        rootId);
        assertThat(memberships).isEqualTo(1);

        Integer auditEvents =
                jdbc.queryForObject(
                        """
            SELECT count(*) FROM fw_node_relation_audit_event
            WHERE relation_id IN (
                SELECT id FROM fw_node_relation
                WHERE source_node_id=? AND target_node_id=?
                  AND relation_type='AUTH.MEMBER_OF'
            ) AND actor_kind='FRAMEWORK' AND actor_node_id=? AND operation='CREATE'
            """,
                        Integer.class,
                        human.id(),
                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                        rootId);
        assertThat(auditEvents).isEqualTo(1);

        AuthenticatedContext actorContext =
                new AuthenticatedContext(null, null, human.id(), Map.of());
        UUID roleId =
                authRoleService.createRole(
                        "Managed role", "created by platform administrator", actorContext);
        assertThat(service.get(roleId).status()).isEqualTo("ACTIVE");
        var reservedRole = service.get(PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        assertThatThrownBy(() -> service.archive(reservedRole.id(), reservedRole.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Reserved platform security Nodes cannot be archived");
        assertThatThrownBy(
                        () ->
                                service.update(
                                        reservedRole.id(),
                                        new NodeDtos.UpdateRequest(
                                                "Changed administrator",
                                                null,
                                                reservedRole.revision())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Reserved platform security Node cannot be updated");
        assertThatThrownBy(() -> service.delete(reservedRole.id(), reservedRole.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Reserved platform security Node cannot be deleted");

        jdbc.update(
                """
            UPDATE fw_node_relation SET valid_from=?,valid_until=?
            WHERE source_node_id=? AND target_node_id=? AND relation_type='AUTH.MEMBER_OF'
            """,
                OffsetDateTime.now(clock).minusDays(1),
                OffsetDateTime.now(clock).minusSeconds(1),
                human.id(),
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        assertThatThrownBy(
                        () ->
                                authRoleService.createRole(
                                        "Expired admin role", "must be denied", actorContext))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Platform Administrator membership is required");
    }

    @Test
    void roleActionGrantsUseExactGateNodeAndSupportMultipleActionsPerTarget() throws Exception {
        var human =
                service.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                rootId,
                                rootId,
                                "Grant administrator",
                                null));
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", human.id());
        new PlatformBootstrap(
                        dsl,
                        nodeRelationService,
                        objectMapper,
                        platformRoleCatalogRegistrar,
                        human.id().toString())
                .initialize();
        AuthenticatedContext actorContext =
                new AuthenticatedContext(null, null, human.id(), Map.of());

        UUID roleId =
                authRoleService.createRole("Document reviewer", "review permissions", actorContext);
        var target =
                service.create(
                        new NodeDtos.CreateRequest(
                                typeId, rootId, rootId, "Document service", null));
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", target.id());

        var schema = objectMapper.readTree("{\"type\":\"object\"}");
        var readEntry =
                new NodeManifest.Entry(
                        "documents.read",
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        schema,
                        schema);
        var writeEntry =
                new NodeManifest.Entry(
                        "documents.write",
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        schema,
                        schema);
        gateRegistry.register(
                new NodeManifest(
                        "1",
                        target.id(),
                        "APP.demo/RESOURCE",
                        java.util.List.of(readEntry, writeEntry)),
                Map.of(
                        "documents.read", (input, context) -> objectMapper.createObjectNode(),
                        "documents.write", (input, context) -> objectMapper.createObjectNode()));

        try {
            var readGrant =
                    authRoleService.grantAction(
                            roleId,
                            "documents.read",
                            actorContext,
                            OffsetDateTime.now(clock).plusDays(1));
            var writeGrant =
                    authRoleService.grantAction(
                            roleId,
                            "documents.write",
                            actorContext,
                            OffsetDateTime.now(clock).plusDays(1));

            assertThat(readGrant.roleNodeId()).isEqualTo(roleId);
            assertThat(readGrant.action()).isEqualTo("documents.read");
            assertThat(writeGrant.action()).isEqualTo("documents.write");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT count(*) FROM fw_node_relation
                WHERE source_node_id=? AND target_node_id=?
                  AND relation_type='AUTH.GRANTS_ACTION'
                  AND declared_by_node_id=? AND status='ACTIVE'
                """,
                                    Integer.class,
                                    roleId,
                                    target.id(),
                                    rootId))
                    .isEqualTo(2);

            assertThatThrownBy(
                            () ->
                                    authRoleService.grantAction(
                                            roleId,
                                            "documents.read",
                                            actorContext,
                                            OffsetDateTime.now(clock).plusDays(1)))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                    .hasMessageContaining("equivalent live relation");

            var revoked =
                    authRoleService.revokeAction(
                            readGrant.id(), readGrant.revision(), actorContext);
            assertThat(revoked.status()).isEqualTo("REVOKED");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT count(*) FROM fw_node_relation_audit_event
                WHERE relation_id=? AND actor_kind='HUMAN' AND actor_node_id=?
                  AND declared_by_node_id=? AND operation='REVOKE' AND decision='ALLOW'
                """,
                                    Integer.class,
                                    readGrant.id(),
                                    human.id(),
                                    rootId))
                    .isEqualTo(1);
        } finally {
            gateRegistry.unregister(target.id());
        }
    }

    @Test
    void roleAdministrationRejectsHumanWithoutPlatformAdministratorMembership() {
        var human =
                service.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                rootId,
                                rootId,
                                "Unprivileged actor",
                                null));
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", human.id());
        AuthenticatedContext actorContext =
                new AuthenticatedContext(null, null, human.id(), Map.of());

        var administratorRole = service.get(PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        assertThat(administratorRole.typeId()).isEqualTo(PlatformBootstrap.AUTH_ROLE_TYPE_ID);
        assertThat(administratorRole.status()).isEqualTo("ACTIVE");

        assertThatThrownBy(
                        () ->
                                authRoleService.createRole(
                                        "Unauthorized role", "must be denied", actorContext))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Platform Administrator membership is required");

        assertThatThrownBy(
                        () ->
                                authRoleService.assignRole(
                                        human.id(),
                                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                                        actorContext,
                                        OffsetDateTime.now(clock).plusDays(1)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Platform Administrator membership is required");

        assertThatThrownBy(
                        () ->
                                authRoleService.grantAction(
                                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                                        "auth.roles.manage",
                                        actorContext,
                                        OffsetDateTime.now(clock).plusDays(1)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Platform Administrator membership is required");

        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT count(*) FROM fw_node_relation
            WHERE source_node_id=? AND target_node_id=?
              AND relation_type='AUTH.MEMBER_OF' AND status='ACTIVE'
            """,
                                Integer.class,
                                human.id(),
                                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID))
                .isZero();
    }

    @Test
    void rejectsStaleRevision() {
        var created =
                service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Alpha", null));
        service.update(created.id(), new NodeDtos.UpdateRequest("Beta", null, created.revision()));
        assertThatThrownBy(
                        () ->
                                service.update(
                                        created.id(),
                                        new NodeDtos.UpdateRequest(
                                                "Gamma", null, created.revision())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void refusesDeletingNodeWithChildren() {
        var parent =
                service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Parent", null));
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", parent.id());
        service.create(new NodeDtos.CreateRequest(typeId, rootId, parent.id(), "Child", null));
        assertThatThrownBy(() -> service.delete(parent.id(), parent.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void rejectsUnknownTypeOwnerAndParent() {
        assertThatThrownBy(
                        () ->
                                service.create(
                                        new NodeDtos.CreateRequest(
                                                UUID.randomUUID(),
                                                rootId,
                                                rootId,
                                                "Bad type",
                                                null)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                service.create(
                                        new NodeDtos.CreateRequest(
                                                typeId,
                                                UUID.randomUUID(),
                                                rootId,
                                                "Bad owner",
                                                null)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                service.create(
                                        new NodeDtos.CreateRequest(
                                                typeId,
                                                rootId,
                                                UUID.randomUUID(),
                                                "Bad parent",
                                                null)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void tombstonedNodeIsNotReadable() {
        var created =
                service.create(
                        new NodeDtos.CreateRequest(typeId, rootId, rootId, "Disposable", null));
        service.delete(created.id(), created.revision());
        assertThatThrownBy(() -> service.get(created.id()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void listSupportsStablePaginationAndAllowsDuplicateNames() {
        service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Same name", null));
        service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Same name", null));
        var firstPage = service.list(rootId, typeId, "PENDING", 0, 1);
        var secondPage = service.list(rootId, typeId, "PENDING", 1, 1);
        assertThat(firstPage.total()).isEqualTo(2);
        assertThat(firstPage.items()).hasSize(1);
        assertThat(secondPage.items()).hasSize(1);
        assertThat(firstPage.items().get(0).id()).isNotEqualTo(secondPage.items().get(0).id());
    }

    @Test
    void nodeTypeCanBeRegisteredReadAndUsedToCreateNode() {
        var type =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "SERVICE",
                                "Service",
                                rootId,
                                null,
                                null,
                                null,
                                null,
                                "service node type"));
        assertThat(type.status()).isEqualTo("ACTIVE");
        assertThat(type.attributesSchema().get("type").asText()).isEqualTo("object");
        assertThat(nodeTypeService.get(type.id()).code()).isEqualTo("SERVICE");

        var node =
                service.create(
                        new NodeDtos.CreateRequest(
                                type.id(), rootId, rootId, "Service instance", null));
        assertThat(node.typeId()).isEqualTo(type.id());
    }

    @Test
    void nodeTypeUpdateIncrementsRevisionAndSchemaVersionOnlyWhenSchemaChanges() throws Exception {
        var type =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "SCHEMA_TEST",
                                "Schema test",
                                rootId,
                                null,
                                null,
                                null,
                                null,
                                null));
        var schema = objectMapper.readTree("{\"type\":\"object\",\"required\":[\"key\"]}");
        var update =
                new NodeTypeDtos.UpdateRequest(
                        "Schema test v2",
                        schema,
                        objectMapper.readTree("{\"schemaVersion\":2,\"outgoing\":[]}"),
                        objectMapper.readTree("{}"),
                        objectMapper.readTree("{}"),
                        "updated",
                        type.revision());
        var changed = nodeTypeService.update(type.id(), update);
        assertThat(changed.revision()).isEqualTo(type.revision() + 1);
        assertThat(changed.schemaVersion()).isEqualTo(type.schemaVersion() + 1);

        var sameSchema =
                new NodeTypeDtos.UpdateRequest(
                        "Schema test v3",
                        schema,
                        objectMapper.readTree("{\"schemaVersion\":2,\"outgoing\":[]}"),
                        objectMapper.readTree("{}"),
                        objectMapper.readTree("{}"),
                        "updated again",
                        changed.revision());
        var unchanged = nodeTypeService.update(type.id(), sameSchema);
        assertThat(unchanged.schemaVersion()).isEqualTo(changed.schemaVersion());
    }

    @Test
    void nodeTypeRejectsInactiveRegistrarAndNonObjectSchema() throws Exception {
        var pending =
                service.create(
                        new NodeDtos.CreateRequest(
                                typeId, rootId, rootId, "Pending registrar", null));
        assertThatThrownBy(
                        () ->
                                nodeTypeService.create(
                                        new NodeTypeDtos.CreateRequest(
                                                "APP.demo",
                                                "BAD_REGISTRAR",
                                                "Bad registrar",
                                                pending.id(),
                                                null,
                                                null,
                                                null,
                                                null,
                                                null)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        var invalidSchema = objectMapper.readTree("[]");
        assertThatThrownBy(
                        () ->
                                nodeTypeService.create(
                                        new NodeTypeDtos.CreateRequest(
                                                "APP.demo",
                                                "BAD_SCHEMA",
                                                "Bad schema",
                                                rootId,
                                                invalidSchema,
                                                null,
                                                null,
                                                null,
                                                null)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void nodeTypeRetirementIsLogicalAndRevisionProtected() {
        var type =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "RETIRABLE",
                                "Retirable",
                                rootId,
                                null,
                                null,
                                null,
                                null,
                                null));
        nodeTypeService.retire(type.id(), type.revision());
        assertThat(nodeTypeService.get(type.id()).status()).isEqualTo("RETIRED");
        assertThat(nodeTypeService.list("APP.demo", "RETIRED", 0, 20).total()).isEqualTo(1);
        assertThatThrownBy(
                        () ->
                                nodeTypeService.update(
                                        type.id(),
                                        new NodeTypeDtos.UpdateRequest(
                                                "No update",
                                                objectMapper.createObjectNode(),
                                                objectMapper.createObjectNode(),
                                                objectMapper.createObjectNode(),
                                                objectMapper.createObjectNode(),
                                                null,
                                                type.revision())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void nodeTypeRejectsStaleRevisionAndDuplicateCode() throws Exception {
        var type =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "UNIQUE_TYPE",
                                "Unique",
                                rootId,
                                null,
                                null,
                                null,
                                null,
                                null));
        assertThatThrownBy(
                        () ->
                                nodeTypeService.create(
                                        new NodeTypeDtos.CreateRequest(
                                                "APP.demo",
                                                "UNIQUE_TYPE",
                                                "Duplicate",
                                                rootId,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        var update =
                new NodeTypeDtos.UpdateRequest(
                        "Updated",
                        objectMapper.createObjectNode(),
                        objectMapper.readTree("{\"schemaVersion\":2,\"outgoing\":[]}"),
                        objectMapper.createObjectNode(),
                        objectMapper.createObjectNode(),
                        null,
                        type.revision());
        nodeTypeService.update(type.id(), update);
        assertThatThrownBy(() -> nodeTypeService.update(type.id(), update))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void platformBootstrapIsIdempotentAndCreatesReservedRootAndIdentityTypes() throws Exception {
        platformBootstrap.initialize();
        platformBootstrap.initialize();

        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM fw_node_type WHERE id=? AND namespace='SYS' AND code='PLATFORM' AND status='ACTIVE'",
                                Integer.class,
                                PlatformBootstrap.PLATFORM_TYPE_ID))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM fw_node WHERE id=? AND type_id=? AND status='ACTIVE' AND owner_node_id=? AND parent_node_id IS NULL",
                                Integer.class,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID))
                .isEqualTo(1);

        assertSystemType(
                PlatformBootstrap.APP_TYPE_ID,
                "APP",
                """
            {"schemaVersion":2,"outgoing":[
              {"type":"SYS.APP_SERVICE_IDENTITY","targetTypes":["SYS/SERVICE_IDENTITY"],
               "cardinality":"ONE_TO_ONE","uniqueness":"GLOBAL","allowSelf":false,
               "acyclic":false,"declarerPolicy":"PLATFORM_ONLY"},
              {"type":"APP.REQUESTS_ACTION","targetTypes":[],"cardinality":"MANY_TO_MANY",
               "uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,
               "declarerPolicy":"SOURCE_OWNER",
               "attributesSchema":{"type":"object","properties":{
                 "actionId":{"type":"string","minLength":1},
                 "requestedScope":{"type":"object","description":"Legacy request metadata only; Auth does not evaluate this field."},
                 "manifestVersion":{"type":"string","minLength":1},
                 "manifestHash":{"type":"string","pattern":"^[0-9a-f]{64}$"}},
                 "required":["actionId","manifestVersion","manifestHash"],
                 "additionalProperties":false}},
              {"type":"APP.GRANTS_ACTION","targetTypes":[],"cardinality":"MANY_TO_MANY",
               "uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,
               "declarerPolicy":"PLATFORM_ONLY",
               "attributesSchema":{"type":"object","properties":{
                 "actionId":{"type":"string","minLength":1},
                 "approvedScope":{"type":"object","description":"Legacy metadata only; Auth does not evaluate this field."},
                 "requestRelationId":{"type":"string","minLength":1}},
                 "required":["actionId","requestRelationId"],
                 "additionalProperties":false}},
              {"type":"APP.SUSPENDED","targetTypes":["SYS/PLATFORM"],
               "cardinality":"MANY_TO_ONE","uniqueness":"PER_SOURCE","allowSelf":false,
               "acyclic":false,"declarerPolicy":"PLATFORM_ONLY",
               "attributesSchema":{"type":"object","properties":{
                 "reason":{"type":"string","minLength":1,"maxLength":1000}},
                 "required":["reason"],"additionalProperties":false}}
            ]}
            """);
        assertSystemType(
                PlatformBootstrap.APP_INSTANCE_TYPE_ID,
                "APP_INSTANCE",
                """
            {"schemaVersion":2,"outgoing":[
              {"type":"SYS.INSTANCE_OF_APP","targetTypes":["SYS/APP"],
               "cardinality":"MANY_TO_ONE","uniqueness":"PER_SOURCE","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"},
              {"type":"SYS.INSTANCE_USES_IDENTITY","targetTypes":["SYS/SERVICE_IDENTITY"],
               "cardinality":"MANY_TO_ONE","uniqueness":"PER_SOURCE","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """);
        assertSystemType(
                PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
                "SERVICE_IDENTITY",
                "{\"schemaVersion\":2,\"outgoing\":[]}");
        assertSystemType(
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                "HUMAN_IDENTITY",
                """
            {"schemaVersion":2,"outgoing":[
              {"type":"AUTH.MEMBER_OF","targetTypes":["SYS/AUTH_ROLE"],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,
               "acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """);
        assertSystemType(
                PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                "AUTH_ROLE",
                """
            {"schemaVersion":2,"outgoing":[
              {"type":"AUTH.GRANTS_ACTION","targetTypes":[],"cardinality":"MANY_TO_MANY",
               "uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,
               "declarerPolicy":"PLATFORM_ONLY",
               "attributesSchema":{"type":"object","properties":{
                 "actionId":{"type":"string","minLength":1},
                 "approvedScope":{"type":"object"},
                 "requestRelationId":{"type":"string","minLength":1}},
                 "required":["actionId"],
                 "additionalProperties":false}}
            ]}
            """);
    }

    private void assertSystemType(UUID id, String code, String expectedRules) throws Exception {
        var row =
                jdbc.queryForMap(
                        "SELECT namespace,code,status,registered_by_node_id,relation_rules FROM fw_node_type WHERE id=?",
                        id);
        assertThat(row.get("namespace")).isEqualTo("SYS");
        assertThat(row.get("code")).isEqualTo(code);
        assertThat(row.get("status")).isEqualTo("ACTIVE");
        assertThat(row.get("registered_by_node_id")).isEqualTo(PlatformBootstrap.PLATFORM_NODE_ID);
        var actualRules = objectMapper.readTree(String.valueOf(row.get("relation_rules")));
        assertThat(actualRules).isEqualTo(objectMapper.readTree(expectedRules));
    }

    @Test
    void nodeAttributesAreCreatedAndSupportReplacePatchAndClear() throws Exception {
        var node =
                service.create(
                        new NodeDtos.CreateRequest(typeId, rootId, rootId, "With attrs", null));
        var initial = nodeAttrService.get(node.id());
        assertThat(initial.attributes().isEmpty()).isTrue();
        assertThat(initial.version()).isEqualTo(1);

        var replaced =
                nodeAttrService.replace(
                        node.id(),
                        new NodeAttrDtos.ReplaceRequest(
                                objectMapper.readTree("{\"title\":\"first\",\"nested\":{\"x\":1}}"),
                                initial.version()));
        assertThat(replaced.version()).isEqualTo(2);
        var patched =
                nodeAttrService.patch(
                        node.id(),
                        new NodeAttrDtos.PatchRequest(
                                objectMapper.readTree(
                                        "{\"title\":\"next\",\"nested\":{\"x\":null,\"y\":2}}"),
                                replaced.version()));
        assertThat(patched.attributes().get("title").asText()).isEqualTo("next");
        assertThat(patched.attributes().get("nested").has("x")).isFalse();
        assertThat(patched.attributes().get("nested").get("y").asInt()).isEqualTo(2);

        var cleared = nodeAttrService.clear(node.id(), patched.version());
        assertThat(cleared.attributes().isEmpty()).isTrue();
        assertThat(cleared.version()).isEqualTo(4);
    }

    @Test
    void nodeAttributesEnforceNodeTypeSchemaAndOptimisticVersion() throws Exception {
        var schema =
                objectMapper.readTree(
                        """
            {"type":"object","properties":{"label":{"type":"string"}},"additionalProperties":false}
            """);
        var type =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "STRICT_ATTRS",
                                "Strict attributes",
                                rootId,
                                schema,
                                null,
                                null,
                                null,
                                null));
        var node =
                service.create(
                        new NodeDtos.CreateRequest(type.id(), rootId, rootId, "Strict node", null));
        var initial = nodeAttrService.get(node.id());
        assertThatThrownBy(
                        () ->
                                nodeAttrService.replace(
                                        node.id(),
                                        new NodeAttrDtos.ReplaceRequest(
                                                objectMapper.readTree("{\"unknown\":true}"),
                                                initial.version())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        var saved =
                nodeAttrService.replace(
                        node.id(),
                        new NodeAttrDtos.ReplaceRequest(
                                objectMapper.readTree("{\"label\":\"valid\"}"), initial.version()));
        assertThatThrownBy(
                        () ->
                                nodeAttrService.replace(
                                        node.id(),
                                        new NodeAttrDtos.ReplaceRequest(
                                                objectMapper.readTree("{\"label\":\"stale\"}"),
                                                initial.version())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(saved.version()).isEqualTo(2);
    }

    @Test
    void nodeTypeSchemaCannotInvalidateExistingNodeAttributes() throws Exception {
        var schema =
                objectMapper.readTree(
                        """
            {"type":"object","properties":{"label":{"type":"string"}},"additionalProperties":false}
            """);
        var type =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "SCHEMA_GUARD",
                                "Schema guard",
                                rootId,
                                schema,
                                null,
                                null,
                                null,
                                null));
        var node =
                service.create(
                        new NodeDtos.CreateRequest(
                                type.id(), rootId, rootId, "Guarded node", null));
        var attr = nodeAttrService.get(node.id());
        nodeAttrService.replace(
                node.id(),
                new NodeAttrDtos.ReplaceRequest(
                        objectMapper.readTree("{\"label\":\"text\"}"), attr.version()));

        var incompatible =
                objectMapper.readTree(
                        """
            {"type":"object","properties":{"label":{"type":"integer"}},"additionalProperties":false}
            """);
        var request =
                new NodeTypeDtos.UpdateRequest(
                        "Schema guard v2",
                        incompatible,
                        objectMapper.readTree("{\"schemaVersion\":2,\"outgoing\":[]}"),
                        objectMapper.createObjectNode(),
                        objectMapper.createObjectNode(),
                        null,
                        type.revision());
        assertThatThrownBy(() -> nodeTypeService.update(type.id(), request))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(nodeTypeService.get(type.id()).schemaVersion()).isEqualTo(type.schemaVersion());
        assertThat(nodeAttrService.get(node.id()).attributes().get("label").asText())
                .isEqualTo("text");
    }

    @Test
    void nodeAttributesSupportBatchRead() {
        var first =
                service.create(
                        new NodeDtos.CreateRequest(typeId, rootId, rootId, "Batch one", null));
        var second =
                service.create(
                        new NodeDtos.CreateRequest(typeId, rootId, rootId, "Batch two", null));
        var batch =
                nodeAttrService.batchGet(java.util.List.of(first.id(), second.id(), first.id()));
        assertThat(batch.items()).hasSize(2);
        assertThat(batch.items())
                .extracting(NodeAttrDtos.NodeAttrView::nodeId)
                .containsExactlyInAnyOrder(first.id(), second.id());
    }

    @Test
    void nodeCreationValidatesAndPersistsInitialAttributes() throws Exception {
        var schema =
                objectMapper.readTree(
                        """
            {"type":"object","properties":{"label":{"type":"string"}},"required":["label"],"additionalProperties":false}
            """);
        var type =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "REQUIRED_ATTR",
                                "Required attribute",
                                rootId,
                                schema,
                                null,
                                null,
                                null,
                                null));
        assertThatThrownBy(
                        () ->
                                service.create(
                                        new NodeDtos.CreateRequest(
                                                type.id(),
                                                rootId,
                                                rootId,
                                                "Missing required attribute",
                                                null)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        var node =
                service.create(
                        new NodeDtos.CreateRequest(
                                type.id(),
                                rootId,
                                rootId,
                                "Has required attribute",
                                null,
                                objectMapper.readTree("{\"label\":\"present\"}")));
        assertThat(nodeAttrService.get(node.id()).attributes().get("label").asText())
                .isEqualTo("present");
    }

    @Test
    void frameworkAuthorizationHonorsExactValidityBoundariesForHumanAndAppGrants() {
        Instant base = Instant.parse("2026-12-09T12:00:00Z");
        OffsetDateTime start = OffsetDateTime.ofInstant(base.plusSeconds(5), ZoneId.of("UTC"));
        OffsetDateTime end = OffsetDateTime.ofInstant(base.plusSeconds(10), ZoneId.of("UTC"));
        UUID target = createActiveNode(typeId, "Authorization expiry target");

        UUID human = createActiveNode(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID, "Expiry Human");
        UUID role = createActiveNode(PlatformBootstrap.AUTH_ROLE_TYPE_ID, "Expiry Human Role");
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        human,
                        "AUTH.MEMBER_OF",
                        role,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        role,
                        "AUTH.GRANTS_ACTION",
                        target,
                        rootId,
                        start,
                        end,
                        objectMapper.createObjectNode().put("actionId", "document.read")));

        UUID app = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Expiry App");
        UUID serviceIdentity =
                createActiveNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Expiry Service");
        UUID appInstance =
                createActiveNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Expiry App Instance");
        var appContext =
                new AuthenticatedContext(
                        "expiry-client",
                        serviceIdentity,
                        null,
                        Map.of(
                                "appNodeId",
                                app.toString(),
                                "instanceNodeId",
                                appInstance.toString()));
        var request =
                nodeRelationService.create(
                        new NodeRelationDtos.CreateRequest(
                                app,
                                "APP.REQUESTS_ACTION",
                                target,
                                app,
                                null,
                                null,
                                objectMapper
                                        .createObjectNode()
                                        .put("actionId", "document.read")
                                        .put("manifestVersion", "1")
                                        .put("manifestHash", "a".repeat(64))),
                        appContext);
        nodeRelationService.createAppActionGrant(
                new NodeRelationDtos.CreateRequest(
                        app,
                        "APP.GRANTS_ACTION",
                        target,
                        rootId,
                        null,
                        null,
                        objectMapper
                                .createObjectNode()
                                .put("actionId", "document.read")
                                .put("requestRelationId", request.id().toString())),
                human);

        var context =
                new AuthenticatedContext(
                        "expiry-client",
                        serviceIdentity,
                        human,
                        Map.of("appNodeId", app.toString()));

        clock.set(base.plusSeconds(4));
        assertThatThrownBy(
                        () ->
                                frameworkActionAuthorization.authorize(
                                        target, "document.read", context, true, true))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("HUMAN_ACTION_GRANT_MISSING");

        clock.set(base.plusSeconds(5));
        frameworkActionAuthorization.authorize(target, "document.read", context, true, true);

        clock.set(base.plusSeconds(10));
        assertThatThrownBy(
                        () ->
                                frameworkActionAuthorization.authorize(
                                        target, "document.read", context, true, true))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("HUMAN_ACTION_GRANT_MISSING");

        UUID secondHuman =
                createActiveNode(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID, "App expiry Human");
        UUID secondRole =
                createActiveNode(PlatformBootstrap.AUTH_ROLE_TYPE_ID, "App expiry Human Role");
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        secondHuman,
                        "AUTH.MEMBER_OF",
                        secondRole,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        secondRole,
                        "AUTH.GRANTS_ACTION",
                        target,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode().put("actionId", "document.read")));

        UUID secondApp = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Time Limited App");
        UUID secondService =
                createActiveNode(
                        PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Time Limited App Service");
        UUID secondInstance =
                createActiveNode(
                        PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Time Limited App Instance");
        var secondAppContext =
                new AuthenticatedContext(
                        "time-limited-client",
                        secondService,
                        null,
                        Map.of(
                                "appNodeId",
                                secondApp.toString(),
                                "instanceNodeId",
                                secondInstance.toString()));
        var secondRequest =
                nodeRelationService.create(
                        new NodeRelationDtos.CreateRequest(
                                secondApp,
                                "APP.REQUESTS_ACTION",
                                target,
                                secondApp,
                                null,
                                null,
                                objectMapper
                                        .createObjectNode()
                                        .put("actionId", "document.read")
                                        .put("manifestVersion", "1")
                                        .put("manifestHash", "a".repeat(64))),
                        secondAppContext);
        nodeRelationService.createAppActionGrant(
                new NodeRelationDtos.CreateRequest(
                        secondApp,
                        "APP.GRANTS_ACTION",
                        target,
                        rootId,
                        OffsetDateTime.ofInstant(base.plusSeconds(15), ZoneId.of("UTC")),
                        OffsetDateTime.ofInstant(base.plusSeconds(20), ZoneId.of("UTC")),
                        objectMapper
                                .createObjectNode()
                                .put("actionId", "document.read")
                                .put("requestRelationId", secondRequest.id().toString())),
                secondHuman);

        var secondContext =
                new AuthenticatedContext(
                        "time-limited-client",
                        secondService,
                        secondHuman,
                        Map.of("appNodeId", secondApp.toString()));
        clock.set(base.plusSeconds(14));
        assertThatThrownBy(
                        () ->
                                frameworkActionAuthorization.authorize(
                                        target, "document.read", secondContext, true, true))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("APP_ACTION_GRANT_MISSING");

        clock.set(base.plusSeconds(15));
        frameworkActionAuthorization.authorize(target, "document.read", secondContext, true, true);

        clock.set(base.plusSeconds(20));
        assertThatThrownBy(
                        () ->
                                frameworkActionAuthorization.authorize(
                                        target, "document.read", secondContext, true, true))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("APP_ACTION_GRANT_MISSING");
    }

    @Test
    void nodeRelationsSupportCreateReadUpdateSuspendActivateAndRevoke() throws Exception {
        var rules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"USES","targetTypes":["APP.demo/RESOURCE"],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "REL_SOURCE",
                                "Relation source",
                                rootId,
                                null,
                                rules,
                                null,
                                null,
                                null));
        UUID source = createActiveNode(sourceType.id(), "Relation source node");
        UUID target = createActiveNode(typeId, "Relation target node");

        var relation =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                source,
                                "USES",
                                target,
                                rootId,
                                null,
                                null,
                                objectMapper.createObjectNode()));
        assertThat(relation.status()).isEqualTo("ACTIVE");
        assertThat(relation.effective()).isTrue();
        assertThat(nodeRelationService.get(relation.id()).targetNodeId()).isEqualTo(target);
        assertThat(nodeRelationService.list(source, null, "USES", "ACTIVE", 0, 20).total())
                .isEqualTo(1);

        var updated =
                nodeRelationService.update(
                        relation.id(),
                        new NodeRelationDtos.UpdateRequest(
                                OffsetDateTime.now(clock).plusHours(1), relation.revision()));
        var suspended = nodeRelationService.suspend(relation.id(), updated.revision());
        assertThat(suspended.status()).isEqualTo("SUSPENDED");
        assertThat(suspended.effective()).isFalse();
        var activated = nodeRelationService.activate(relation.id(), suspended.revision());
        assertThat(activated.status()).isEqualTo("ACTIVE");
        assertThat(activated.effective()).isTrue();
        nodeRelationService.revoke(relation.id(), activated.revision());
        assertThat(nodeRelationService.get(relation.id()).status()).isEqualTo("REVOKED");
        assertThat(
                        jdbc.queryForList(
                                """
            SELECT operation FROM fw_node_relation_audit_event
            WHERE relation_id=? ORDER BY occurred_at,id
            """,
                                String.class,
                                relation.id()))
                .containsExactlyInAnyOrder(
                        "CREATE", "UPDATE_VALIDITY", "SUSPEND", "ACTIVATE", "REVOKE");
        assertThatThrownBy(
                        () -> nodeRelationService.activate(relation.id(), activated.revision() + 1))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void servicePrincipalCanDeclareOnlyForItsAuthenticatedAppAndCreationIsAudited()
            throws Exception {
        UUID app = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Authenticated App");
        UUID otherApp = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "Other App");
        UUID serviceIdentity =
                createActiveNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Service actor");
        UUID instance =
                createActiveNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID, "Service instance");
        UUID target = createActiveNode(typeId, "Requested action");

        var context =
                new AuthenticatedContext(
                        "audited-client",
                        serviceIdentity,
                        null,
                        Map.of("appNodeId", app.toString(), "instanceNodeId", instance.toString()));
        var requestAttributes =
                objectMapper.readTree(
                        """
            {"actionId":"document.read","requestedScope":{},"manifestVersion":"1.0.0","manifestHash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}
            """);
        var request =
                new NodeRelationDtos.CreateRequest(
                        app, "APP.REQUESTS_ACTION", target, app, null, null, requestAttributes);

        var relation = nodeRelationService.create(request, context);

        assertThat(relation.status()).isEqualTo("ACTIVE");
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_node_relation_audit_event
            WHERE relation_id=? AND actor_kind='SERVICE' AND actor_node_id=?
              AND declared_by_node_id=? AND operation='CREATE' AND decision='ALLOW'
              AND decision_context->>'declarerPolicy'='SOURCE_OWNER'
              AND decision_context->>'authorizationBasis'='AUTHENTICATED_SOURCE_OWNER'
            """,
                                Integer.class,
                                relation.id(),
                                serviceIdentity,
                                app))
                .isEqualTo(1);

        var spoofedDeclarer =
                new NodeRelationDtos.CreateRequest(
                        app,
                        "APP.REQUESTS_ACTION",
                        target,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode());
        assertThatThrownBy(() -> nodeRelationService.create(spoofedDeclarer, context))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        var otherSource =
                new NodeRelationDtos.CreateRequest(
                        otherApp,
                        "APP.REQUESTS_ACTION",
                        target,
                        otherApp,
                        null,
                        null,
                        objectMapper.createObjectNode());
        assertThatThrownBy(() -> nodeRelationService.create(otherSource, context))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        UUID human = createActiveNode(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID, "Human principal");
        UUID role = createActiveNode(PlatformBootstrap.AUTH_ROLE_TYPE_ID, "Platform role");
        var humanContext = new AuthenticatedContext(null, null, human, Map.of());
        var selfMembership =
                new NodeRelationDtos.CreateRequest(
                        human,
                        "AUTH.MEMBER_OF",
                        role,
                        human,
                        null,
                        null,
                        objectMapper.createObjectNode());
        assertThatThrownBy(() -> nodeRelationService.create(selfMembership, humanContext))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("restricted to platform declaration");
    }

    @Test
    void nodeTypeCannotChangePlatformOnlyRelationsToSourceOwnerPolicy() throws Exception {
        var platformRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[
              {"type":"MEMBER_OF","targetTypes":["APP.demo/RESOURCE"],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL",
               "allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "DECLARER_POLICY",
                                "Declarer policy",
                                rootId,
                                null,
                                platformRules,
                                null,
                                null,
                                null));
        UUID source = createActiveNode(sourceType.id(), "Policy source");
        UUID target = createActiveNode(typeId, "Policy target");
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        source,
                        "MEMBER_OF",
                        target,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));

        var sourceOwnerRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[
              {"type":"MEMBER_OF","targetTypes":["APP.demo/RESOURCE"],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL",
               "allowSelf":false,"acyclic":false,"declarerPolicy":"SOURCE_OWNER"}
            ]}
            """);
        var current = nodeTypeService.get(sourceType.id());
        var update =
                new NodeTypeDtos.UpdateRequest(
                        current.name(),
                        current.attributesSchema(),
                        sourceOwnerRules,
                        current.lifecycleRules(),
                        current.parentRules(),
                        current.description(),
                        current.revision());

        assertThatThrownBy(() -> nodeTypeService.update(sourceType.id(), update))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("New declarerPolicy would invalidate existing relation");
    }

    @Test
    void nodeRelationRulesEnforceTargetTypeUniquenessAndCardinality() throws Exception {
        var rules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"OWNS","targetTypes":["APP.demo/RESOURCE"],
              "cardinality":"ONE_TO_ONE","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "ONE_TO_ONE_SOURCE",
                                "One to one source",
                                rootId,
                                null,
                                rules,
                                null,
                                null,
                                null));
        UUID source = createActiveNode(sourceType.id(), "Owner");
        UUID firstTarget = createActiveNode(typeId, "First target");
        UUID secondTarget = createActiveNode(typeId, "Second target");

        var relation =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                source,
                                "OWNS",
                                firstTarget,
                                rootId,
                                null,
                                null,
                                objectMapper.createObjectNode()));
        assertThatThrownBy(
                        () ->
                                nodeRelationService.createPlatformManaged(
                                        new NodeRelationDtos.CreateRequest(
                                                source,
                                                "OWNS",
                                                firstTarget,
                                                rootId,
                                                null,
                                                null,
                                                objectMapper.createObjectNode())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                nodeRelationService.createPlatformManaged(
                                        new NodeRelationDtos.CreateRequest(
                                                source,
                                                "OWNS",
                                                secondTarget,
                                                rootId,
                                                null,
                                                null,
                                                objectMapper.createObjectNode())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        UUID secondSource = createActiveNode(sourceType.id(), "Second owner");
        assertThatThrownBy(
                        () ->
                                nodeRelationService.createPlatformManaged(
                                        new NodeRelationDtos.CreateRequest(
                                                secondSource,
                                                "OWNS",
                                                firstTarget,
                                                rootId,
                                                null,
                                                null,
                                                objectMapper.createObjectNode())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(relation.status()).isEqualTo("ACTIVE");
    }

    @Test
    void nodeTypeRuleUpdateCannotInvalidateExistingRelationTargets() throws Exception {
        var initialRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"USES","targetTypes":["APP.demo/RESOURCE"],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "RULE_UPDATE_TARGET_GUARD",
                                "Rule update target guard",
                                rootId,
                                null,
                                initialRules,
                                null,
                                null,
                                null));
        UUID source = createActiveNode(sourceType.id(), "Guarded source");
        UUID target = createActiveNode(typeId, "Existing target");
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        source,
                        "USES",
                        target,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));

        var current = nodeTypeService.get(sourceType.id());
        var incompatibleRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"USES","targetTypes":["APP.demo/OTHER"],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var update =
                new NodeTypeDtos.UpdateRequest(
                        current.name(),
                        current.attributesSchema(),
                        incompatibleRules,
                        current.lifecycleRules(),
                        current.parentRules(),
                        current.description(),
                        current.revision());

        assertThatThrownBy(() -> nodeTypeService.update(sourceType.id(), update))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("targetTypes rule would invalidate existing relation");
        assertThat(nodeTypeService.get(sourceType.id()).revision()).isEqualTo(current.revision());
    }

    @Test
    void nodeTypeRuleUpdateCannotTightenCardinalityBelowExistingRelations() throws Exception {
        var initialRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"LINKS","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "RULE_UPDATE_CARDINALITY_GUARD",
                                "Rule update cardinality guard",
                                rootId,
                                null,
                                initialRules,
                                null,
                                null,
                                null));
        UUID source = createActiveNode(sourceType.id(), "Cardinality source");
        UUID firstTarget = createActiveNode(typeId, "First target");
        UUID secondTarget = createActiveNode(typeId, "Second target");
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        source,
                        "LINKS",
                        firstTarget,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        source,
                        "LINKS",
                        secondTarget,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));

        var current = nodeTypeService.get(sourceType.id());
        var incompatibleRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"LINKS","targetTypes":[],
              "cardinality":"MANY_TO_ONE","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var update =
                new NodeTypeDtos.UpdateRequest(
                        current.name(),
                        current.attributesSchema(),
                        incompatibleRules,
                        current.lifecycleRules(),
                        current.parentRules(),
                        current.description(),
                        current.revision());

        assertThatThrownBy(() -> nodeTypeService.update(sourceType.id(), update))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("cardinality rule would invalidate existing");
        assertThat(nodeTypeService.get(sourceType.id()).revision()).isEqualTo(current.revision());
    }

    @Test
    void nodeTypeRuleUpdateCannotIntroduceUniquenessThatCollidesWithExistingRelations()
            throws Exception {
        var initialRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"LINKS","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "RULE_UPDATE_UNIQUENESS_GUARD",
                                "Rule update uniqueness guard",
                                rootId,
                                null,
                                initialRules,
                                null,
                                null,
                                null));
        UUID source = createActiveNode(sourceType.id(), "Uniqueness source");
        UUID firstTarget = createActiveNode(typeId, "First target");
        UUID secondTarget = createActiveNode(typeId, "Second target");
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        source,
                        "LINKS",
                        firstTarget,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        source,
                        "LINKS",
                        secondTarget,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));

        var current = nodeTypeService.get(sourceType.id());
        var incompatibleRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"LINKS","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"PER_SOURCE","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var update =
                new NodeTypeDtos.UpdateRequest(
                        current.name(),
                        current.attributesSchema(),
                        incompatibleRules,
                        current.lifecycleRules(),
                        current.parentRules(),
                        current.description(),
                        current.revision());

        assertThatThrownBy(() -> nodeTypeService.update(sourceType.id(), update))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("uniqueness rule would invalidate existing");
        assertThat(nodeTypeService.get(sourceType.id()).revision()).isEqualTo(current.revision());
    }

    @Test
    void nodeTypeUniquenessModeChangeRebuildsPersistedIdentityKeys() throws Exception {
        var initialRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"LINKS","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "RULE_UPDATE_KEY_REWRITE",
                                "Rule update key rewrite",
                                rootId,
                                null,
                                initialRules,
                                null,
                                null,
                                null));
        UUID source = createActiveNode(sourceType.id(), "Uniqueness source");
        UUID firstTarget = createActiveNode(typeId, "First target");
        UUID secondTarget = createActiveNode(typeId, "Second target");
        var relation =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                source,
                                "LINKS",
                                firstTarget,
                                rootId,
                                null,
                                null,
                                objectMapper.createObjectNode()));

        var current = nodeTypeService.get(sourceType.id());
        var updatedRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"LINKS","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"PER_SOURCE","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var update =
                new NodeTypeDtos.UpdateRequest(
                        current.name(),
                        current.attributesSchema(),
                        updatedRules,
                        current.lifecycleRules(),
                        current.parentRules(),
                        current.description(),
                        current.revision());

        nodeTypeService.update(sourceType.id(), update);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT uniqueness_key->>'mode' FROM fw_node_relation WHERE id=?",
                                String.class,
                                relation.id()))
                .isEqualTo("PER_SOURCE");

        assertThatThrownBy(
                        () ->
                                nodeRelationService.createPlatformManaged(
                                        new NodeRelationDtos.CreateRequest(
                                                source,
                                                "LINKS",
                                                secondTarget,
                                                rootId,
                                                null,
                                                null,
                                                objectMapper.createObjectNode())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void nodeTypeRuleUpdateCannotIntroduceAcyclicPolicyOverExistingCycle() throws Exception {
        var initialRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"DEPENDS_ON","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "RULE_UPDATE_CYCLE_GUARD",
                                "Rule update cycle guard",
                                rootId,
                                null,
                                initialRules,
                                null,
                                null,
                                null));
        UUID first = createActiveNode(sourceType.id(), "Cycle A");
        UUID second = createActiveNode(sourceType.id(), "Cycle B");
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        first,
                        "DEPENDS_ON",
                        second,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        second,
                        "DEPENDS_ON",
                        first,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));

        var current = nodeTypeService.get(sourceType.id());
        var incompatibleRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"DEPENDS_ON","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":true,
              "declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var update =
                new NodeTypeDtos.UpdateRequest(
                        current.name(),
                        current.attributesSchema(),
                        incompatibleRules,
                        current.lifecycleRules(),
                        current.parentRules(),
                        current.description(),
                        current.revision());

        assertThatThrownBy(() -> nodeTypeService.update(sourceType.id(), update))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("acyclic rule would invalidate existing");
        assertThat(nodeTypeService.get(sourceType.id()).revision()).isEqualTo(current.revision());
    }

    @Test
    void relationEffectivenessUsesOneInjectedClockInstant() throws Exception {
        var rules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"VALID_DURING","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "CLOCK_RELATION",
                                "Clock relation",
                                rootId,
                                null,
                                rules,
                                null,
                                null,
                                null));
        UUID source = createActiveNode(sourceType.id(), "Clock source");
        UUID target = createActiveNode(typeId, "Clock target");
        OffsetDateTime validFrom = OffsetDateTime.now(clock).plusSeconds(5);
        OffsetDateTime validUntil = validFrom.plusSeconds(5);

        var relation =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                source,
                                "VALID_DURING",
                                target,
                                rootId,
                                validFrom,
                                validUntil,
                                objectMapper.createObjectNode()));
        assertThat(relation.effective()).isFalse();

        clock.set(validFrom.toInstant());
        assertThat(nodeRelationService.get(relation.id()).effective()).isTrue();

        clock.set(validUntil.toInstant());
        assertThat(nodeRelationService.get(relation.id()).effective()).isFalse();
        relationExpiryScheduler.expireDueRelations();
        assertThat(nodeRelationService.get(relation.id()).status()).isEqualTo("EXPIRED");
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_node_relation_audit_event
            WHERE relation_id=? AND operation='EXPIRE' AND actor_kind='FRAMEWORK'
            """,
                                Integer.class,
                                relation.id()))
                .isEqualTo(1);
    }

    @Test
    void relationAttributesAreValidatedAndReturnedFromPersistence() throws Exception {
        var rules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"REQUESTS_ACTION","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY",
              "attributesSchema":{"type":"object","properties":{
                "actionId":{"type":"string","minLength":1},
                "requestedScope":{"type":"object"}
              },"required":["actionId","requestedScope"],"additionalProperties":false}}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "RELATION_ATTRS",
                                "Relation attributes",
                                rootId,
                                null,
                                rules,
                                null,
                                null,
                                null));
        UUID source = createActiveNode(sourceType.id(), "Capability requester");
        UUID target = createActiveNode(typeId, "Action target");
        var attributes =
                objectMapper.readTree(
                        """
            {"actionId":"document.read","requestedScope":{"documentId":"doc-123"}}
            """);

        var relation =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                source, "REQUESTS_ACTION", target, rootId, null, null, attributes));

        assertThat(relation.attributes()).isEqualTo(attributes);
        assertThat(nodeRelationService.get(relation.id()).attributes()).isEqualTo(attributes);
        assertThat(
                        nodeRelationService
                                .list(source, null, "REQUESTS_ACTION", "ACTIVE", 0, 20)
                                .items()
                                .get(0)
                                .attributes())
                .isEqualTo(attributes);

        assertThatThrownBy(
                        () ->
                                nodeRelationService.createPlatformManaged(
                                        new NodeRelationDtos.CreateRequest(
                                                source,
                                                "REQUESTS_ACTION",
                                                createActiveNode(typeId, "Second action target"),
                                                rootId,
                                                null,
                                                null,
                                                objectMapper.readTree(
                                                        "{\"actionId\":\"document.write\"}"))))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void nodeTypeRuleUpdateCannotInvalidateExistingRelationAttributes() throws Exception {
        var initialRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"GRANTS_ACTION","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY",
              "attributesSchema":{"type":"object","properties":{
                "actionId":{"type":"string"},
                "approvedScope":{"type":"object"}
              },"required":["actionId","approvedScope"],"additionalProperties":false}}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "RELATION_ATTRS_GUARD",
                                "Relation attributes guard",
                                rootId,
                                null,
                                initialRules,
                                null,
                                null,
                                null));
        UUID source = createActiveNode(sourceType.id(), "Role");
        UUID target = createActiveNode(typeId, "Action");
        var attributes =
                objectMapper.readTree(
                        """
            {"actionId":"document.read","approvedScope":{"documentId":"doc-123"}}
            """);
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        source, "GRANTS_ACTION", target, rootId, null, null, attributes));

        var current = nodeTypeService.get(sourceType.id());
        var incompatibleRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"GRANTS_ACTION","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY",
              "attributesSchema":{"type":"object","properties":{
                "actionId":{"type":"string"},
                "requestedScope":{"type":"object"}
              },"required":["actionId","requestedScope"],"additionalProperties":false}}]}
            """);
        var update =
                new NodeTypeDtos.UpdateRequest(
                        current.name(),
                        current.attributesSchema(),
                        incompatibleRules,
                        current.lifecycleRules(),
                        current.parentRules(),
                        current.description(),
                        current.revision());

        assertThatThrownBy(() -> nodeTypeService.update(sourceType.id(), update))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("attributesSchema would invalidate existing relation");
        assertThat(nodeTypeService.get(sourceType.id()).revision()).isEqualTo(current.revision());
    }

    @Test
    void selfRelationsRequireAndRetainExplicitNodeTypePolicy() throws Exception {
        var allowSelfRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"ANNOTATES","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":true,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "SELF_RELATION_POLICY",
                                "Self relation policy",
                                rootId,
                                null,
                                allowSelfRules,
                                null,
                                null,
                                null));
        UUID node = createActiveNode(sourceType.id(), "Self relation node");

        var relation =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                node,
                                "ANNOTATES",
                                node,
                                rootId,
                                null,
                                null,
                                objectMapper.createObjectNode()));
        assertThat(relation.sourceNodeId()).isEqualTo(relation.targetNodeId());

        var current = nodeTypeService.get(sourceType.id());
        var disallowSelfRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"ANNOTATES","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var update =
                new NodeTypeDtos.UpdateRequest(
                        current.name(),
                        current.attributesSchema(),
                        disallowSelfRules,
                        current.lifecycleRules(),
                        current.parentRules(),
                        current.description(),
                        current.revision());

        assertThatThrownBy(() -> nodeTypeService.update(sourceType.id(), update))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("disallow self relation");
    }

    @Test
    void relationCardinalityUsesDirectionalSourceAndTargetLimits() throws Exception {
        var oneToManyRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"LINKS","targetTypes":[],
              "cardinality":"ONE_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var oneToManyType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "ONE_TO_MANY_SOURCE",
                                "One to many source",
                                rootId,
                                null,
                                oneToManyRules,
                                null,
                                null,
                                null));
        UUID firstSource = createActiveNode(oneToManyType.id(), "First source");
        UUID secondSource = createActiveNode(oneToManyType.id(), "Second source");
        UUID firstTarget = createActiveNode(typeId, "First target");
        UUID secondTarget = createActiveNode(typeId, "Second target");

        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        firstSource,
                        "LINKS",
                        firstTarget,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        firstSource,
                        "LINKS",
                        secondTarget,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        assertThatThrownBy(
                        () ->
                                nodeRelationService.createPlatformManaged(
                                        new NodeRelationDtos.CreateRequest(
                                                secondSource,
                                                "LINKS",
                                                firstTarget,
                                                rootId,
                                                null,
                                                null,
                                                objectMapper.createObjectNode())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        var manyToOneRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"LINKS","targetTypes":[],
              "cardinality":"MANY_TO_ONE","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var manyToOneType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "MANY_TO_ONE_SOURCE",
                                "Many to one source",
                                rootId,
                                null,
                                manyToOneRules,
                                null,
                                null,
                                null));
        UUID thirdSource = createActiveNode(manyToOneType.id(), "Third source");
        UUID fourthSource = createActiveNode(manyToOneType.id(), "Fourth source");
        UUID thirdTarget = createActiveNode(typeId, "Third target");
        UUID fourthTarget = createActiveNode(typeId, "Fourth target");

        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        thirdSource,
                        "LINKS",
                        thirdTarget,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));
        assertThatThrownBy(
                        () ->
                                nodeRelationService.createPlatformManaged(
                                        new NodeRelationDtos.CreateRequest(
                                                thirdSource,
                                                "LINKS",
                                                fourthTarget,
                                                rootId,
                                                null,
                                                null,
                                                objectMapper.createObjectNode())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        nodeRelationService.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        fourthSource,
                        "LINKS",
                        thirdTarget,
                        rootId,
                        null,
                        null,
                        objectMapper.createObjectNode()));
    }

    @Test
    void concurrentOneToManyCreatesSerializeOnIncomingCardinalityDomain() throws Exception {
        var rules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"ASSIGNED_TO","targetTypes":[],
              "cardinality":"ONE_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "CONCURRENT_INCOMING",
                                "Concurrent incoming",
                                rootId,
                                null,
                                rules,
                                null,
                                null,
                                null));
        UUID firstSource = createActiveNode(sourceType.id(), "Concurrent source one");
        UUID secondSource = createActiveNode(sourceType.id(), "Concurrent source two");
        UUID sharedTarget = createActiveNode(typeId, "Shared target");

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first =
                    executor.submit(
                            () ->
                                    attemptRelationCreate(
                                            firstSource,
                                            sharedTarget,
                                            "ASSIGNED_TO",
                                            ready,
                                            start));
            Future<Boolean> second =
                    executor.submit(
                            () ->
                                    attemptRelationCreate(
                                            secondSource,
                                            sharedTarget,
                                            "ASSIGNED_TO",
                                            ready,
                                            start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            boolean firstCreated = first.get(10, TimeUnit.SECONDS);
            boolean secondCreated = second.get(10, TimeUnit.SECONDS);
            assertThat((firstCreated ? 1 : 0) + (secondCreated ? 1 : 0)).isEqualTo(1);
            assertThat(
                            nodeRelationService
                                    .list(null, sharedTarget, "ASSIGNED_TO", "ACTIVE", 0, 20)
                                    .total())
                    .isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentManyToOneCreatesSerializeOnOutgoingCardinalityDomain() throws Exception {
        var rules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"OWNS","targetTypes":[],
              "cardinality":"MANY_TO_ONE","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "CONCURRENT_OUTGOING",
                                "Concurrent outgoing",
                                rootId,
                                null,
                                rules,
                                null,
                                null,
                                null));
        UUID sharedSource = createActiveNode(sourceType.id(), "Shared source");
        UUID firstTarget = createActiveNode(typeId, "Target one");
        UUID secondTarget = createActiveNode(typeId, "Target two");

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first =
                    executor.submit(
                            () ->
                                    attemptRelationCreate(
                                            sharedSource, firstTarget, "OWNS", ready, start));
            Future<Boolean> second =
                    executor.submit(
                            () ->
                                    attemptRelationCreate(
                                            sharedSource, secondTarget, "OWNS", ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            boolean firstCreated = first.get(10, TimeUnit.SECONDS);
            boolean secondCreated = second.get(10, TimeUnit.SECONDS);
            assertThat((firstCreated ? 1 : 0) + (secondCreated ? 1 : 0)).isEqualTo(1);
            assertThat(
                            nodeRelationService
                                    .list(sharedSource, null, "OWNS", "ACTIVE", 0, 20)
                                    .total())
                    .isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentOpposingEdgesSerializeOnAcyclicGraphDomain() throws Exception {
        var rules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"DEPENDS_ON","targetTypes":[],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":true,
              "declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "CONCURRENT_ACYCLIC",
                                "Concurrent acyclic",
                                rootId,
                                null,
                                rules,
                                null,
                                null,
                                null));
        UUID first = createActiveNode(sourceType.id(), "Concurrent A");
        UUID second = createActiveNode(sourceType.id(), "Concurrent B");

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> forward =
                    executor.submit(
                            () -> attemptRelationCreate(first, second, "DEPENDS_ON", ready, start));
            Future<Boolean> reverse =
                    executor.submit(
                            () -> attemptRelationCreate(second, first, "DEPENDS_ON", ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            boolean forwardCreated = forward.get(10, TimeUnit.SECONDS);
            boolean reverseCreated = reverse.get(10, TimeUnit.SECONDS);
            assertThat((forwardCreated ? 1 : 0) + (reverseCreated ? 1 : 0)).isEqualTo(1);
            assertThat(nodeRelationService.list(null, null, "DEPENDS_ON", "ACTIVE", 0, 20).total())
                    .isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    private boolean attemptRelationCreate(
            UUID source,
            UUID target,
            String relationType,
            CountDownLatch ready,
            CountDownLatch start)
            throws Exception {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS))
            throw new IllegalStateException("Concurrent test start timed out");
        try {
            nodeRelationService.createPlatformManaged(
                    new NodeRelationDtos.CreateRequest(
                            source,
                            relationType,
                            target,
                            rootId,
                            null,
                            null,
                            objectMapper.createObjectNode()));
            return true;
        } catch (org.springframework.web.server.ResponseStatusException rejected) {
            return false;
        }
    }

    @Test
    void sameRelationTypeIsIsolatedBySourceNodeType() throws Exception {
        var rules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"SHARES_TARGET","targetTypes":[],
              "cardinality":"ONE_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var firstType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "SHARED_RELATION_A",
                                "Shared relation A",
                                rootId,
                                null,
                                rules,
                                null,
                                null,
                                null));
        var secondType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "SHARED_RELATION_B",
                                "Shared relation B",
                                rootId,
                                null,
                                rules,
                                null,
                                null,
                                null));
        UUID firstSource = createActiveNode(firstType.id(), "Source A");
        UUID secondSource = createActiveNode(secondType.id(), "Source B");
        UUID sharedTarget = createActiveNode(typeId, "Shared target");

        var first =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                firstSource,
                                "SHARES_TARGET",
                                sharedTarget,
                                rootId,
                                null,
                                null,
                                objectMapper.createObjectNode()));
        var second =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                secondSource,
                                "SHARES_TARGET",
                                sharedTarget,
                                rootId,
                                null,
                                null,
                                objectMapper.createObjectNode()));

        assertThat(first.status()).isEqualTo("ACTIVE");
        assertThat(second.status()).isEqualTo("ACTIVE");
    }

    @Test
    void acyclicRelationRuleRejectsCyclesAndExpiredKeyCanBeReused() throws Exception {
        var rules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"DEPENDS_ON","targetTypes":["APP.demo/ACYCLIC"],
              "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,
              "acyclic":true,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var sourceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "ACYCLIC",
                                "Acyclic",
                                rootId,
                                null,
                                rules,
                                null,
                                null,
                                null));
        UUID first = createActiveNode(sourceType.id(), "A");
        UUID second = createActiveNode(sourceType.id(), "B");
        var relation =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                first,
                                "DEPENDS_ON",
                                second,
                                rootId,
                                null,
                                null,
                                objectMapper.createObjectNode()));
        assertThatThrownBy(
                        () ->
                                nodeRelationService.createPlatformManaged(
                                        new NodeRelationDtos.CreateRequest(
                                                second,
                                                "DEPENDS_ON",
                                                first,
                                                rootId,
                                                null,
                                                null,
                                                objectMapper.createObjectNode())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        jdbc.update(
                """
            UPDATE fw_node_relation
            SET valid_from=?,valid_until=?
            WHERE id=?
            """,
                OffsetDateTime.now(clock).minusSeconds(2),
                OffsetDateTime.now(clock).minusSeconds(1),
                relation.id());
        var replacement =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                first,
                                "DEPENDS_ON",
                                second,
                                rootId,
                                null,
                                null,
                                objectMapper.createObjectNode()));
        assertThat(nodeRelationService.get(relation.id()).status()).isEqualTo("EXPIRED");
        assertThat(replacement.status()).isEqualTo("ACTIVE");
    }

    @Test
    void namespacedManyToOneRelationsSupportSharedAppAndSingleAppPerInstance() throws Exception {
        var appType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "APP",
                                "Application",
                                rootId,
                                null,
                                null,
                                null,
                                null,
                                null));
        var instanceRules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[{"type":"APP.INSTANCE_OF_APP","targetTypes":["APP.demo/APP"],
              "cardinality":"MANY_TO_ONE","uniqueness":"PER_SOURCE","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}]}
            """);
        var instanceType =
                nodeTypeService.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.demo",
                                "APP_INSTANCE",
                                "Application instance",
                                rootId,
                                null,
                                instanceRules,
                                null,
                                null,
                                null));

        UUID app = createActiveNode(appType.id(), "App");
        UUID secondApp = createActiveNode(appType.id(), "Second App");
        UUID firstInstance = createActiveNode(instanceType.id(), "Instance one");
        UUID secondInstance = createActiveNode(instanceType.id(), "Instance two");

        var first =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                firstInstance,
                                "APP.INSTANCE_OF_APP",
                                app,
                                rootId,
                                null,
                                null,
                                objectMapper.createObjectNode()));
        var second =
                nodeRelationService.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                secondInstance,
                                "APP.INSTANCE_OF_APP",
                                app,
                                rootId,
                                null,
                                null,
                                objectMapper.createObjectNode()));

        assertThat(first.status()).isEqualTo("ACTIVE");
        assertThat(second.status()).isEqualTo("ACTIVE");
        assertThat(
                        nodeRelationService
                                .list(null, app, "APP.INSTANCE_OF_APP", "ACTIVE", 0, 20)
                                .total())
                .isEqualTo(2);

        assertThatThrownBy(
                        () ->
                                nodeRelationService.createPlatformManaged(
                                        new NodeRelationDtos.CreateRequest(
                                                firstInstance,
                                                "APP.INSTANCE_OF_APP",
                                                secondApp,
                                                rootId,
                                                null,
                                                null,
                                                objectMapper.createObjectNode())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void appNodeCannotCreateSystemRelation() {
        UUID appNode = createActiveNode(typeId, "Application-owned node");
        UUID identity =
                createActiveNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID, "Service identity");

        assertThatThrownBy(
                        () ->
                                nodeRelationService.createPlatformManaged(
                                        new NodeRelationDtos.CreateRequest(
                                                appNode,
                                                "SYS.APP_SERVICE_IDENTITY",
                                                identity,
                                                rootId,
                                                null,
                                                null,
                                                objectMapper.createObjectNode())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("SYS relations require a SYS source NodeType");
    }

    @Test
    void publicRelationApiCannotCreateSystemRelationFromSystemNode() {
        UUID instance =
                createActiveNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID, "System app instance");
        UUID app = createActiveNode(PlatformBootstrap.APP_TYPE_ID, "System app");

        assertThatThrownBy(
                        () ->
                                nodeRelationService.createPlatformManaged(
                                        new NodeRelationDtos.CreateRequest(
                                                instance,
                                                "SYS.INSTANCE_OF_APP",
                                                app,
                                                rootId,
                                                null,
                                                null,
                                                objectMapper.createObjectNode())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("trusted Framework services");
    }

    @Test
    void systemNodeTypesCannotBeUpdatedOrRetiredThroughPublicService() {
        var systemType = nodeTypeService.get(PlatformBootstrap.APP_TYPE_ID);
        var update =
                new NodeTypeDtos.UpdateRequest(
                        "Attempted mutation",
                        objectMapper.createObjectNode(),
                        objectMapper.createObjectNode(),
                        objectMapper.createObjectNode(),
                        objectMapper.createObjectNode(),
                        "must be rejected",
                        systemType.revision());

        assertThatThrownBy(() -> nodeTypeService.update(systemType.id(), update))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("System NodeTypes are managed by Framework bootstrap");
        assertThatThrownBy(() -> nodeTypeService.retire(systemType.id(), systemType.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("System NodeTypes cannot be retired");
    }

    private UUID createActiveNode(UUID nodeTypeId, String name) {
        var node =
                service.create(new NodeDtos.CreateRequest(nodeTypeId, rootId, rootId, name, null));
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", node.id());
        return node.id();
    }
}
