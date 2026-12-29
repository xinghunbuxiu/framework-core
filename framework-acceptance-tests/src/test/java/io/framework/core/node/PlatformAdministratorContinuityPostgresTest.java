package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.human.HumanCredentialDtos;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.authorization.role.AuthRoleService;
import io.framework.testing.PostgresTestDatabase;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(classes = FrameworkCoreApplication.class)
class PlatformAdministratorContinuityPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_admin_continuity");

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
    @Autowired PlatformBootstrap bootstrap;
    @Autowired HumanIdentityService humans;
    @Autowired AuthRoleRelationStore roleRelations;
    @Autowired NodeRelationService relationService;
    @Autowired AuthRoleService roles;
    @Autowired NodeService nodes;
    @Autowired JdbcTemplate jdbc;
    @Autowired DSLContext dsl;
    @Autowired ObjectMapper mapper;
    @Autowired Clock clock;
    @Autowired PlatformTransactionManager transactionManager;

    @BeforeEach
    void initializePlatform() {
        jdbc.update(
                """
            UPDATE fw_platform_bootstrap_state
            SET status='PENDING', human_node_id=NULL, completed_at=NULL
            WHERE state_key='INITIAL_ADMINISTRATOR'
            """);
        bootstrap.initialize();
        jdbc.update(
                """
            DELETE FROM fw_node_relation_audit_event
            WHERE relation_id IN (
                SELECT id FROM fw_node_relation WHERE source_node_type_id=?
            )
            """,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        jdbc.update(
                "DELETE FROM fw_node_relation WHERE source_node_type_id=?",
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        jdbc.update(
                """
            DELETE FROM fw_auth_human_refresh_token_audit_event
            WHERE human_node_id IN (SELECT id FROM fw_node WHERE type_id=?)
            """,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        jdbc.update(
                """
            DELETE FROM fw_auth_human_session_audit_event
            WHERE human_node_id IN (SELECT id FROM fw_node WHERE type_id=?)
            """,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        jdbc.update(
                """
            DELETE FROM fw_auth_human_credential_audit_event
            WHERE human_node_id IN (SELECT id FROM fw_node WHERE type_id=?)
            """,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        jdbc.update(
                """
            DELETE FROM fw_auth_human_refresh_token
            WHERE session_id IN (
                SELECT id FROM fw_auth_human_session
                WHERE human_identity_node_id IN (SELECT id FROM fw_node WHERE type_id=?)
            )
            """,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        jdbc.update(
                """
            DELETE FROM fw_auth_human_session
            WHERE human_identity_node_id IN (SELECT id FROM fw_node WHERE type_id=?)
            """,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        jdbc.update(
                """
            DELETE FROM fw_auth_human_credential
            WHERE human_identity_node_id IN (SELECT id FROM fw_node WHERE type_id=?)
            """,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        jdbc.update(
                """
            DELETE FROM fw_node_attr
            WHERE node_id IN (SELECT id FROM fw_node WHERE type_id=?)
            """,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        jdbc.update(
                "DELETE FROM fw_node WHERE type_id=?", PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
    }

    @Test
    void lastPermanentAdministratorCannotBeRevokedOrDeleted() {
        HumanCredentialDtos.CreatedIdentity admin = createHuman("last-admin");
        NodeRelationDtos.RelationView membership =
                createAdministratorMembership(admin.humanIdentityNodeId());

        assertThatThrownBy(
                        () ->
                                roles.revokeMembership(
                                        membership.id(),
                                        membership.revision(),
                                        context(admin.humanIdentityNodeId())))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        error ->
                                assertThat(
                                                ((ResponseStatusException) error)
                                                        .getStatusCode()
                                                        .value())
                                        .isEqualTo(409));

        assertThatThrownBy(() -> nodes.archive(admin.humanIdentityNodeId(), 1))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        error ->
                                assertThat(
                                                ((ResponseStatusException) error)
                                                        .getStatusCode()
                                                        .value())
                                        .isEqualTo(403));

        assertThatThrownBy(() -> nodes.delete(admin.humanIdentityNodeId(), 1))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        error ->
                                assertThat(
                                                ((ResponseStatusException) error)
                                                        .getStatusCode()
                                                        .value())
                                        .isEqualTo(403));

        assertThat(activePermanentAdministratorCount()).isEqualTo(1);
    }

    @Test
    void administratorMembershipMustBePermanent() {
        HumanCredentialDtos.CreatedIdentity first = createHuman("permanent-admin");
        createAdministratorMembership(first.humanIdentityNodeId());
        HumanCredentialDtos.CreatedIdentity second = createHuman("temporary-admin");

        assertThatThrownBy(
                        () ->
                                roles.assignRole(
                                        second.humanIdentityNodeId(),
                                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                                        context(first.humanIdentityNodeId()),
                                        OffsetDateTime.now(clock).plusMinutes(10)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must be permanent");

        assertThat(activePermanentAdministratorCount()).isEqualTo(1);
    }

    @Test
    void concurrentAdministratorRevocationsCannotRemoveTheLastAdministrator() throws Exception {
        HumanCredentialDtos.CreatedIdentity first = createHuman("concurrent-admin-one");
        NodeRelationDtos.RelationView firstMembership =
                createAdministratorMembership(first.humanIdentityNodeId());
        HumanCredentialDtos.CreatedIdentity second = createHuman("concurrent-admin-two");
        AuthRoleService.Membership secondMembership =
                roles.assignRole(
                        second.humanIdentityNodeId(),
                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                        context(first.humanIdentityNodeId()),
                        null);

        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var firstAttempt =
                    executor.submit(
                            () ->
                                    revokeAfter(
                                            start,
                                            firstMembership.id(),
                                            firstMembership.revision(),
                                            first.humanIdentityNodeId()));
            var secondAttempt =
                    executor.submit(
                            () ->
                                    revokeAfter(
                                            start,
                                            secondMembership.id(),
                                            secondMembership.revision(),
                                            second.humanIdentityNodeId()));
            start.countDown();

            int successfulRevocations =
                    (firstAttempt.get(20, TimeUnit.SECONDS) ? 1 : 0)
                            + (secondAttempt.get(20, TimeUnit.SECONDS) ? 1 : 0);
            assertThat(successfulRevocations).isEqualTo(1);
            assertThat(activePermanentAdministratorCount()).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void demotedAdministratorIdentityStillCannotBeDeleted() {
        HumanCredentialDtos.CreatedIdentity first = createHuman("retained-admin");
        NodeRelationDtos.RelationView firstMembership =
                createAdministratorMembership(first.humanIdentityNodeId());
        HumanCredentialDtos.CreatedIdentity second = createHuman("remaining-admin");
        roles.assignRole(
                second.humanIdentityNodeId(),
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                context(first.humanIdentityNodeId()),
                null);

        roles.revokeMembership(
                firstMembership.id(),
                firstMembership.revision(),
                context(first.humanIdentityNodeId()));

        assertThat(activePermanentAdministratorCount()).isEqualTo(1);
        assertThatThrownBy(() -> nodes.archive(first.humanIdentityNodeId(), 1))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        error ->
                                assertThat(
                                                ((ResponseStatusException) error)
                                                        .getStatusCode()
                                                        .value())
                                        .isEqualTo(403));
        assertThatThrownBy(() -> nodes.delete(first.humanIdentityNodeId(), 1))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        error ->
                                assertThat(
                                                ((ResponseStatusException) error)
                                                        .getStatusCode()
                                                        .value())
                                        .isEqualTo(403));
    }

    @Test
    void completedBootstrapFailsClosedWhenNoPermanentAdministratorRemains() {
        HumanCredentialDtos.CreatedIdentity admin = createHuman("startup-guard-admin");
        NodeRelationDtos.RelationView membership =
                createAdministratorMembership(admin.humanIdentityNodeId());
        jdbc.update(
                """
            UPDATE fw_platform_bootstrap_state
            SET status='COMPLETED', human_node_id=?, completed_at=CURRENT_TIMESTAMP
            WHERE state_key='INITIAL_ADMINISTRATOR'
            """,
                admin.humanIdentityNodeId());
        jdbc.update("UPDATE fw_node_relation SET status='REVOKED' WHERE id=?", membership.id());

        assertThatThrownBy(bootstrap::initialize)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no active permanent administrator");
    }

    @Test
    void failedInitialProvisioningRollsBackAndLeavesMarkerRetryable() {
        String identifier = "retry-admin-" + UUID.randomUUID() + "@example.test";
        var invalid =
                new InitialPlatformAdministratorProvisioner(
                        dsl,
                        clock,
                        authenticationProvisioning,
                        relationService,
                        mapper,
                        "Retry Administrator",
                        identifier,
                        "short");
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThatThrownBy(
                        () ->
                                transaction.executeWithoutResult(
                                        status -> invalid.provisionAfterPlatformBootstrap()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        error ->
                                assertThat(
                                                ((ResponseStatusException) error)
                                                        .getStatusCode()
                                                        .value())
                                        .isEqualTo(400));

        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM fw_platform_bootstrap_state WHERE state_key='INITIAL_ADMINISTRATOR'",
                                String.class))
                .isEqualTo(PlatformBootstrapState.PENDING);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM fw_auth_human_credential WHERE normalized_identifier=lower(?)",
                                Integer.class,
                                identifier))
                .isZero();

        var retry =
                new InitialPlatformAdministratorProvisioner(
                        dsl,
                        clock,
                        authenticationProvisioning,
                        relationService,
                        mapper,
                        "Retry Administrator",
                        identifier,
                        "a-strong-password-123");
        transaction.executeWithoutResult(status -> retry.provisionAfterPlatformBootstrap());

        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM fw_platform_bootstrap_state WHERE state_key='INITIAL_ADMINISTRATOR'",
                                String.class))
                .isEqualTo(PlatformBootstrapState.COMPLETED);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM fw_auth_human_credential WHERE normalized_identifier=lower(?)",
                                Integer.class,
                                identifier))
                .isEqualTo(1);
    }

    @Test
    void initialAdministratorProvisioningIsPersistentlyOneShot() {
        var provisioner =
                new InitialPlatformAdministratorProvisioner(
                        dsl,
                        clock,
                        authenticationProvisioning,
                        relationService,
                        mapper,
                        "Initial Administrator",
                        "initial-admin@example.test",
                        "a-strong-password-123");
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> provisioner.provisionAfterPlatformBootstrap());

        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM fw_platform_bootstrap_state WHERE state_key='INITIAL_ADMINISTRATOR'",
                                String.class))
                .isEqualTo("COMPLETED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM fw_auth_human_credential WHERE normalized_identifier='initial-admin@example.test'",
                                Integer.class))
                .isEqualTo(1);

        var secondAttempt =
                new InitialPlatformAdministratorProvisioner(
                        dsl,
                        clock,
                        authenticationProvisioning,
                        relationService,
                        mapper,
                        "Replacement Administrator",
                        "replacement-admin@example.test",
                        "another-strong-password-123");
        assertThatThrownBy(
                        () ->
                                transaction.executeWithoutResult(
                                        status -> secondAttempt.provisionAfterPlatformBootstrap()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already completed");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM fw_auth_human_credential WHERE normalized_identifier='replacement-admin@example.test'",
                                Integer.class))
                .isZero();
    }

    private boolean revokeAfter(
            CountDownLatch start, UUID membershipId, long revision, UUID actorId) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        try {
            roles.revokeMembership(membershipId, revision, context(actorId));
            return true;
        } catch (ResponseStatusException expected) {
            if (expected.getStatusCode().value() != 409 && expected.getStatusCode().value() != 403)
                throw expected;
            return false;
        }
    }

    private HumanCredentialDtos.CreatedIdentity createHuman(String suffix) {
        return humans.create(
                "Administrator " + suffix,
                suffix + "-" + UUID.randomUUID() + "@example.test",
                "a-strong-password-123");
    }

    private NodeRelationDtos.RelationView createAdministratorMembership(UUID humanNodeId) {
        return roleRelations.createMembership(
                humanNodeId, PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID, humanNodeId, null);
    }

    private AuthenticatedContext context(UUID humanNodeId) {
        return new AuthenticatedContext(null, null, humanNodeId, Map.of());
    }

    private int activePermanentAdministratorCount() {
        return jdbc.queryForObject(
                """
            SELECT COUNT(*)
            FROM fw_node_relation r
            JOIN fw_node h ON h.id=r.source_node_id
            WHERE r.source_node_type_id=?
              AND r.target_node_id=?
              AND r.declared_by_node_id=?
              AND r.relation_type='AUTH.MEMBER_OF'
              AND r.status='ACTIVE'
              AND r.valid_from <= CURRENT_TIMESTAMP
              AND r.valid_until IS NULL
              AND h.status='ACTIVE'
            """,
                Integer.class,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                PlatformBootstrap.PLATFORM_NODE_ID);
    }
}
