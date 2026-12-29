package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.auth.internal.human.HumanTokenService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.testing.PostgresTestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(classes = FrameworkCoreApplication.class)
class HumanIdentityPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("framework_human");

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
    @Autowired PlatformBootstrap bootstrap;
    @Autowired HumanIdentityService humans;
    @Autowired HumanTokenService humanTokens;
    @Autowired NodeRelationService relations;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        jdbc.update("DELETE FROM fw_auth_oauth_grant_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_session_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_refresh_token_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_credential_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_refresh_token");
        jdbc.update("DELETE FROM fw_auth_human_session");
        jdbc.update("DELETE FROM fw_auth_human_credential");
    }

    @Test
    void createsHumanIdentityAndAuthenticatesPasswordWithoutStoringPlaintext() {
        var created = humans.create("Test Human", "Person@Example.com", "a-strong-password-123");
        assertThat(created.humanIdentityNodeId()).isNotNull();
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_credential_audit_event
            WHERE credential_id=? AND human_node_id=? AND actor_type='SYSTEM'
              AND actor_system_code='HUMAN_IDENTITY_PROVISIONING'
              AND operation='CREATE' AND before_status IS NULL
              AND after_status='ACTIVE' AND after_failed_attempts=0
              AND reason_code='IDENTITY_PROVISIONED'
            """,
                                Integer.class,
                                created.credentialId(),
                                created.humanIdentityNodeId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM fw_node WHERE id=?",
                                String.class,
                                created.humanIdentityNodeId()))
                .isEqualTo("ACTIVE");
        String storedHash =
                jdbc.queryForObject(
                        "SELECT password_hash FROM fw_auth_human_credential WHERE id=?",
                        String.class,
                        created.credentialId());
        assertThat(storedHash).startsWith("pbkdf2-sha256$").doesNotContain("a-strong-password-123");

        var principal = humans.authenticatePassword("person@example.com", "a-strong-password-123");
        assertThat(principal.humanIdentityNodeId()).isEqualTo(created.humanIdentityNodeId());
        assertThat(principal.credentialId()).isEqualTo(created.credentialId());
        assertThatThrownBy(
                        () -> humans.authenticatePassword("PERSON@example.com", "wrong-password"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void passwordChangeUpdatesCredentialAndRevokesEverySessionAndRefreshToken() {
        var created =
                humans.create(
                        "Password Change Human",
                        "password-change@example.com",
                        "old-password-12345");
        var first =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "password-change@example.com", "old-password-12345"));
        var second =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "password-change@example.com", "old-password-12345"));
        var context = humanTokens.validate(first.accessToken());

        humans.changePassword(context, "old-password-12345", "new-password-67890");

        assertThatThrownBy(() -> humanTokens.validate(first.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(() -> humanTokens.validate(second.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(() -> humanTokens.refresh(first.refreshToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                humans.authenticatePassword(
                                        "password-change@example.com", "old-password-12345"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(
                        humans.authenticatePassword(
                                        "password-change@example.com", "new-password-67890")
                                .humanIdentityNodeId())
                .isEqualTo(created.humanIdentityNodeId());

        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_session
            WHERE human_identity_node_id=? AND status='REVOKED'
            """,
                                Integer.class,
                                created.humanIdentityNodeId()))
                .isEqualTo(2);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_refresh_token t
            JOIN fw_auth_human_session s ON s.id=t.session_id
            WHERE s.human_identity_node_id=? AND t.status='REVOKED'
            """,
                                Integer.class,
                                created.humanIdentityNodeId()))
                .isEqualTo(2);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_credential_audit_event
            WHERE credential_id=? AND actor_type='HUMAN' AND actor_node_id=?
              AND actor_system_code IS NULL AND operation='CHANGE_PASSWORD'
              AND before_status='ACTIVE' AND after_status='ACTIVE'
              AND after_failed_attempts=0 AND reason_code='PASSWORD_CHANGED'
            """,
                                Integer.class,
                                created.credentialId(),
                                created.humanIdentityNodeId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_session_audit_event
            WHERE human_node_id=? AND actor_type='SYSTEM'
              AND actor_system_code='HUMAN_CREDENTIAL_LIFECYCLE'
              AND operation='REVOKE' AND reason_code='PASSWORD_CHANGED'
            """,
                                Integer.class,
                                created.humanIdentityNodeId()))
                .isEqualTo(2);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_refresh_token_audit_event
            WHERE human_node_id=? AND actor_type='SYSTEM'
              AND actor_system_code='HUMAN_CREDENTIAL_LIFECYCLE'
              AND operation='REVOKE' AND reason_code='PASSWORD_CHANGED'
            """,
                                Integer.class,
                                created.humanIdentityNodeId()))
                .isEqualTo(2);
    }

    @Test
    void passwordChangePreservesPlatformAdministratorMembership() {
        var created =
                humans.create(
                        "Password Change Administrator",
                        "password-change-admin@example.com",
                        "old-password-12345");
        var membership =
                relations.createPlatformManaged(
                        new NodeRelationDtos.CreateRequest(
                                created.humanIdentityNodeId(),
                                NodeCodes.AUTH_MEMBER_OF,
                                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                null,
                                null,
                                new ObjectMapper().createObjectNode()));
        var issued =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "password-change-admin@example.com", "old-password-12345"));
        humans.changePassword(
                humanTokens.validate(issued.accessToken()),
                "old-password-12345",
                "new-password-67890");

        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT status FROM fw_node_relation WHERE id=?
            """,
                                String.class,
                                membership.id()))
                .isEqualTo("ACTIVE");
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT status FROM fw_node WHERE id=?
            """,
                                String.class,
                                created.humanIdentityNodeId()))
                .isEqualTo("ACTIVE");
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_node_relation
            WHERE source_node_id=? AND target_node_id=?
              AND relation_type='AUTH.MEMBER_OF' AND status='ACTIVE'
            """,
                                Integer.class,
                                created.humanIdentityNodeId(),
                                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID))
                .isEqualTo(1);
    }

    @Test
    void passwordChangeRejectsWrongCurrentPasswordWithoutRevokingSessions() {
        var created =
                humans.create(
                        "Password Change Wrong Current",
                        "password-wrong-current@example.com",
                        "old-password-12345");
        var issued =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "password-wrong-current@example.com", "old-password-12345"));
        var context = humanTokens.validate(issued.accessToken());

        assertThatThrownBy(
                        () ->
                                humans.changePassword(
                                        context,
                                        "incorrect-current-password",
                                        "new-password-67890"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT failed_attempts FROM fw_auth_human_credential WHERE id=?
            """,
                                Integer.class,
                                created.credentialId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT status FROM fw_auth_human_session WHERE id=?
            """,
                                String.class,
                                issued.sessionId()))
                .isEqualTo("ACTIVE");
        assertThat(humanTokens.validate(issued.accessToken()).humanNodeId())
                .isEqualTo(created.humanIdentityNodeId());
        assertThatThrownBy(
                        () ->
                                humans.authenticatePassword(
                                        "password-wrong-current@example.com", "new-password-67890"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void passwordChangeRollsBackCredentialAndSessionRevocationWhenAuditFails() {
        var created =
                humans.create(
                        "Password Change Audit Failure",
                        "password-change-audit@example.com",
                        "old-password-12345");
        var issued =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "password-change-audit@example.com", "old-password-12345"));
        var context = humanTokens.validate(issued.accessToken());
        String originalHash =
                jdbc.queryForObject(
                        "SELECT password_hash FROM fw_auth_human_credential WHERE id=?",
                        String.class,
                        created.credentialId());
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_credential_audit_event
            ADD CONSTRAINT ck_test_reject_human_password_change
            CHECK (operation <> 'CHANGE_PASSWORD') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    humans.changePassword(
                                            context, "old-password-12345", "new-password-67890"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT password_hash FROM fw_auth_human_credential WHERE id=?",
                                    String.class,
                                    created.credentialId()))
                    .isEqualTo(originalHash);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_auth_human_session WHERE id=?
                """,
                                    String.class,
                                    issued.sessionId()))
                    .isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_auth_human_refresh_token WHERE session_id=?
                """,
                                    String.class,
                                    issued.sessionId()))
                    .isEqualTo("ACTIVE");
            assertThat(humanTokens.validate(issued.accessToken()).humanNodeId())
                    .isEqualTo(created.humanIdentityNodeId());
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_credential_audit_event DROP CONSTRAINT ck_test_reject_human_password_change");
        }
    }

    @Test
    void passwordChangeRollsBackWhenSessionRevocationAuditFails() {
        var created =
                humans.create(
                        "Password Change Session Audit Failure",
                        "password-change-session-audit@example.com",
                        "old-password-12345");
        var issued =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "password-change-session-audit@example.com", "old-password-12345"));
        var context = humanTokens.validate(issued.accessToken());
        String originalHash =
                jdbc.queryForObject(
                        "SELECT password_hash FROM fw_auth_human_credential WHERE id=?",
                        String.class,
                        created.credentialId());
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_session_audit_event
            ADD CONSTRAINT ck_test_reject_password_change_session_revoke
            CHECK (reason_code <> 'PASSWORD_CHANGED') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    humans.changePassword(
                                            context, "old-password-12345", "new-password-67890"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT password_hash FROM fw_auth_human_credential WHERE id=?",
                                    String.class,
                                    created.credentialId()))
                    .isEqualTo(originalHash);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_auth_human_session WHERE id=?
                """,
                                    String.class,
                                    issued.sessionId()))
                    .isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_auth_human_refresh_token WHERE session_id=?
                """,
                                    String.class,
                                    issued.sessionId()))
                    .isEqualTo("ACTIVE");
            assertThat(humanTokens.validate(issued.accessToken()).humanNodeId())
                    .isEqualTo(created.humanIdentityNodeId());
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_credential_audit_event
                WHERE credential_id=? AND operation='CHANGE_PASSWORD'
                """,
                                    Integer.class,
                                    created.credentialId()))
                    .isZero();
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_session_audit_event DROP CONSTRAINT ck_test_reject_password_change_session_revoke");
        }
    }

    @Test
    void passwordChangeCannotTargetAnotherHumanCredential() {
        var first =
                humans.create(
                        "Password Change First",
                        "password-change-first@example.com",
                        "first-password-12345");
        var second =
                humans.create(
                        "Password Change Second",
                        "password-change-second@example.com",
                        "second-password-12345");
        var secondSession =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "password-change-second@example.com", "second-password-12345"));
        var firstSession =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "password-change-first@example.com", "first-password-12345"));
        var firstContext = humanTokens.validate(firstSession.accessToken());
        var mismatchedContext =
                new io.framework.api.security.AuthenticatedContext(
                        null,
                        null,
                        first.humanIdentityNodeId(),
                        java.util.Map.of(
                                "credentialId",
                                second.credentialId().toString(),
                                "sessionId",
                                secondSession.sessionId().toString()));

        assertThatThrownBy(
                        () ->
                                humans.changePassword(
                                        mismatchedContext,
                                        "second-password-12345",
                                        "replacement-password-12345"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(humanTokens.validate(firstSession.accessToken()).humanNodeId())
                .isEqualTo(first.humanIdentityNodeId());
        assertThat(humanTokens.validate(secondSession.accessToken()).humanNodeId())
                .isEqualTo(second.humanIdentityNodeId());
        assertThat(firstContext.humanNodeId()).isEqualTo(first.humanIdentityNodeId());
    }

    @Test
    void credentialIdentifierIsUniqueAfterNormalization() {
        humans.create("First", "Person@Example.com", "a-strong-password-123");
        assertThatThrownBy(
                        () ->
                                humans.create(
                                        "Second",
                                        " person@example.COM ",
                                        "another-strong-password"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void suspendedCredentialAndDisabledIdentityCannotAuthenticate() {
        var created = humans.create("Test Human", "person@example.com", "a-strong-password-123");
        jdbc.update(
                """
            UPDATE fw_auth_human_credential SET status='SUSPENDED', revision=revision+1
            WHERE id=?
            """,
                created.credentialId());
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT status FROM fw_auth_human_credential WHERE id=?
            """,
                                String.class,
                                created.credentialId()))
                .isEqualTo("SUSPENDED");
        assertThatThrownBy(
                        () ->
                                humans.authenticatePassword(
                                        "person@example.com", "a-strong-password-123"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        // A new credential demonstrates that the HUMAN Identity itself is checked independently.
        var second = humans.create("Other Human", "other@example.com", "a-strong-password-123");
        jdbc.update(
                "UPDATE fw_node SET status='DISABLED',revision=revision+1 WHERE id=?",
                second.humanIdentityNodeId());
        assertThatThrownBy(
                        () ->
                                humans.authenticatePassword(
                                        "other@example.com", "a-strong-password-123"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void humanAccessTokenIsSignedShortLivedAndOnlineRevocable() {
        var created = humans.create("Token Human", "token@example.com", "a-strong-password-123");
        var principal = humans.authenticatePassword("token@example.com", "a-strong-password-123");
        var issued = humanTokens.issue(principal);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_session_audit_event
            WHERE session_id=? AND human_node_id=? AND credential_id=?
              AND actor_type='HUMAN' AND actor_node_id=?
              AND operation='CREATE' AND before_status IS NULL
              AND after_status='ACTIVE' AND reason_code='LOGIN_SUCCEEDED'
            """,
                                Integer.class,
                                issued.sessionId(),
                                created.humanIdentityNodeId(),
                                created.credentialId(),
                                created.humanIdentityNodeId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_refresh_token_audit_event
            WHERE session_id=? AND human_node_id=? AND actor_type='HUMAN'
              AND actor_node_id=? AND operation='ISSUE'
              AND before_status IS NULL AND after_status='ACTIVE'
              AND reason_code='SESSION_CREATED'
            """,
                                Integer.class,
                                issued.sessionId(),
                                created.humanIdentityNodeId(),
                                created.humanIdentityNodeId()))
                .isEqualTo(1);
        assertThat(issued.tokenType()).isEqualTo("Bearer");
        assertThat(issued.expiresIn()).isEqualTo(300);
        assertThat(issued.refreshToken()).isNotBlank();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM fw_auth_human_refresh_token WHERE session_id=?",
                                Integer.class,
                                issued.sessionId()))
                .isEqualTo(1);

        var context = humanTokens.validate(issued.accessToken());
        assertThat(context.humanNodeId()).isEqualTo(created.humanIdentityNodeId());
        assertThat(context.attributes())
                .containsEntry("credentialId", created.credentialId().toString());

        String tampered =
                issued.accessToken().substring(0, issued.accessToken().length() - 1) + "x";
        assertThatThrownBy(() -> humanTokens.validate(tampered))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        jdbc.update(
                """
            UPDATE fw_auth_human_credential SET status='SUSPENDED', revision=revision+1
            WHERE id=?
            """,
                created.credentialId());
        assertThatThrownBy(() -> humanTokens.validate(issued.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void humanAccessTokenIsInvalidatedByIdentityRevisionAndSessionRevocation() {
        var created = humans.create("Token Human", "token2@example.com", "a-strong-password-123");
        var issued =
                humanTokens.issue(
                        humans.authenticatePassword("token2@example.com", "a-strong-password-123"));
        jdbc.update(
                "UPDATE fw_node SET revision=revision+1 WHERE id=?", created.humanIdentityNodeId());
        assertThatThrownBy(() -> humanTokens.validate(issued.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        humans.create("Logout Human", "logout@example.com", "a-strong-password-123");
        var logoutToken =
                humanTokens.issue(
                        humans.authenticatePassword("logout@example.com", "a-strong-password-123"));
        var logoutContext = humanTokens.validate(logoutToken.accessToken());
        humanTokens.revokeSession(logoutContext);
        assertThatThrownBy(() -> humanTokens.validate(logoutToken.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_session_audit_event
            WHERE session_id=? AND operation='REVOKE' AND actor_type='HUMAN'
              AND actor_node_id=? AND reason_code='USER_LOGOUT'
              AND before_status='ACTIVE' AND after_status='REVOKED'
            """,
                                Integer.class,
                                logoutToken.sessionId(),
                                logoutContext.humanNodeId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_refresh_token_audit_event
            WHERE session_id=? AND actor_type='HUMAN' AND actor_node_id=?
              AND operation='REVOKE' AND reason_code='USER_LOGOUT'
              AND before_status='ACTIVE' AND after_status='REVOKED'
            """,
                                Integer.class,
                                logoutToken.sessionId(),
                                logoutContext.humanNodeId()))
                .isEqualTo(1);
    }

    @Test
    void refreshTokenRotatesAndReuseRevokesTheWholeSession() {
        var created =
                humans.create("Refresh Human", "refresh@example.com", "a-strong-password-123");
        var initial =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "refresh@example.com", "a-strong-password-123"));
        var rotated = humanTokens.refresh(initial.refreshToken());
        assertThat(rotated.sessionId()).isEqualTo(initial.sessionId());
        assertThat(rotated.refreshToken()).isNotEqualTo(initial.refreshToken());
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_refresh_token_audit_event e
            JOIN fw_auth_human_refresh_token old_token ON old_token.id=e.token_id
            JOIN fw_auth_human_refresh_token new_token ON new_token.id=e.related_token_id
            WHERE e.session_id=? AND e.operation='ROTATE'
              AND e.actor_type='HUMAN' AND e.reason_code='REFRESH_TOKEN_ROTATED'
              AND old_token.status='ROTATED' AND new_token.status='ACTIVE'
            """,
                                Integer.class,
                                initial.sessionId()))
                .isEqualTo(1);
        assertThat(humanTokens.validate(rotated.accessToken()).humanNodeId())
                .isEqualTo(created.humanIdentityNodeId());
        assertThatThrownBy(() -> humanTokens.refresh(initial.refreshToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(() -> humanTokens.validate(rotated.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM fw_auth_human_session WHERE id=?",
                                String.class,
                                initial.sessionId()))
                .isEqualTo("REVOKED");
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_session_audit_event
            WHERE session_id=? AND operation='REVOKE' AND actor_type='SYSTEM'
              AND actor_system_code='HUMAN_REFRESH_SECURITY'
              AND reason_code='REFRESH_REUSE_DETECTED'
              AND before_status='ACTIVE' AND after_status='REVOKED'
            """,
                                Integer.class,
                                initial.sessionId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_refresh_token_audit_event
            WHERE session_id=? AND operation='REVOKE' AND actor_type='SYSTEM'
              AND actor_system_code='HUMAN_REFRESH_SECURITY'
              AND reason_code='REFRESH_REUSE_DETECTED'
              AND before_status='ACTIVE' AND after_status='REVOKED'
            """,
                                Integer.class,
                                initial.sessionId()))
                .isEqualTo(1);
    }

    @Test
    void sessionCreationRollsBackWhenLifecycleAuditInsertFails() {
        var created =
                humans.create(
                        "Session Audit Human",
                        "session-audit@example.com",
                        "a-strong-password-123");
        var principal =
                humans.authenticatePassword("session-audit@example.com", "a-strong-password-123");
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_session_audit_event
            ADD CONSTRAINT ck_test_reject_human_session_create
            CHECK (operation <> 'CREATE') NOT VALID
            """);
        try {
            assertThatThrownBy(() -> humanTokens.issue(principal))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_session
                WHERE human_identity_node_id=? AND human_credential_id=?
                """,
                                    Integer.class,
                                    created.humanIdentityNodeId(),
                                    principal.credentialId()))
                    .isZero();
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_refresh_token r
                JOIN fw_auth_human_session s ON s.id=r.session_id
                WHERE s.human_identity_node_id=?
                """,
                                    Integer.class,
                                    principal.humanIdentityNodeId()))
                    .isZero();
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_session_audit_event DROP CONSTRAINT ck_test_reject_human_session_create");
        }
    }

    @Test
    void sessionRevocationRollsBackWhenLifecycleAuditInsertFails() {
        humans.create(
                "Session Revoke Human",
                "session-revoke-audit@example.com",
                "a-strong-password-123");
        var issued =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "session-revoke-audit@example.com", "a-strong-password-123"));
        var context = humanTokens.validate(issued.accessToken());
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_session_audit_event
            ADD CONSTRAINT ck_test_reject_human_session_revoke
            CHECK (operation <> 'REVOKE') NOT VALID
            """);
        try {
            assertThatThrownBy(() -> humanTokens.revokeSession(context))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_auth_human_session WHERE id=?
                """,
                                    String.class,
                                    issued.sessionId()))
                    .isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_refresh_token
                WHERE session_id=? AND status='ACTIVE'
                """,
                                    Integer.class,
                                    issued.sessionId()))
                    .isEqualTo(1);
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_session_audit_event DROP CONSTRAINT ck_test_reject_human_session_revoke");
        }
    }

    @Test
    void replacingPreviousSessionRecordsHumanActorAndReason() {
        var created =
                humans.create(
                        "Session Replacement Human",
                        "session-replaced@example.com",
                        "a-strong-password-123");
        var issued =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "session-replaced@example.com", "a-strong-password-123"));

        humanTokens.revokeRefreshSession(
                issued.refreshToken(),
                io.framework.auth.internal.human.HumanSessionAuditRepository.RevocationReason
                        .SESSION_REPLACED);

        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT status FROM fw_auth_human_session WHERE id=?
            """,
                                String.class,
                                issued.sessionId()))
                .isEqualTo("REVOKED");
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_session_audit_event
            WHERE session_id=? AND human_node_id=? AND actor_type='HUMAN'
              AND actor_node_id=? AND operation='REVOKE'
              AND reason_code='SESSION_REPLACED'
            """,
                                Integer.class,
                                issued.sessionId(),
                                created.humanIdentityNodeId(),
                                created.humanIdentityNodeId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_refresh_token_audit_event
            WHERE session_id=? AND actor_type='HUMAN' AND actor_node_id=?
              AND operation='REVOKE' AND reason_code='SESSION_REPLACED'
            """,
                                Integer.class,
                                issued.sessionId(),
                                created.humanIdentityNodeId()))
                .isEqualTo(1);
    }

    @Test
    void refreshReuseRevocationRollsBackWhenLifecycleAuditInsertFails() {
        humans.create("Refresh Audit Human", "refresh-audit@example.com", "a-strong-password-123");
        var initial =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "refresh-audit@example.com", "a-strong-password-123"));
        var rotated = humanTokens.refresh(initial.refreshToken());
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_session_audit_event
            ADD CONSTRAINT ck_test_reject_human_session_security_revoke
            CHECK (operation <> 'REVOKE') NOT VALID
            """);
        try {
            assertThatThrownBy(() -> humanTokens.refresh(initial.refreshToken()))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_auth_human_session WHERE id=?
                """,
                                    String.class,
                                    initial.sessionId()))
                    .isEqualTo("ACTIVE");
            assertThat(humanTokens.validate(rotated.accessToken()).humanNodeId()).isNotNull();
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_refresh_token
                WHERE session_id=? AND status='ACTIVE'
                """,
                                    Integer.class,
                                    initial.sessionId()))
                    .isEqualTo(1);
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_session_audit_event DROP CONSTRAINT ck_test_reject_human_session_security_revoke");
        }
    }

    @Test
    void refreshTokenIssueRollsBackWhenTokenAuditInsertFails() {
        humans.create(
                "Token Issue Audit Human",
                "token-issue-audit@example.com",
                "a-strong-password-123");
        var principal =
                humans.authenticatePassword(
                        "token-issue-audit@example.com", "a-strong-password-123");
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_refresh_token_audit_event
            ADD CONSTRAINT ck_test_reject_human_refresh_issue
            CHECK (operation <> 'ISSUE') NOT VALID
            """);
        try {
            assertThatThrownBy(() -> humanTokens.issue(principal))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_session
                WHERE human_identity_node_id=?
                """,
                                    Integer.class,
                                    principal.humanIdentityNodeId()))
                    .isZero();
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_refresh_token
                """,
                                    Integer.class))
                    .isZero();
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_session_audit_event
                WHERE human_node_id=?
                """,
                                    Integer.class,
                                    principal.humanIdentityNodeId()))
                    .isZero();
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_refresh_token_audit_event DROP CONSTRAINT ck_test_reject_human_refresh_issue");
        }
    }

    @Test
    void refreshTokenRotationRollsBackWhenTokenAuditInsertFails() {
        humans.create(
                "Token Rotate Audit Human",
                "token-rotate-audit@example.com",
                "a-strong-password-123");
        var initial =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "token-rotate-audit@example.com", "a-strong-password-123"));
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_refresh_token_audit_event
            ADD CONSTRAINT ck_test_reject_human_refresh_rotate
            CHECK (operation <> 'ROTATE') NOT VALID
            """);
        try {
            assertThatThrownBy(() -> humanTokens.refresh(initial.refreshToken()))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_refresh_token
                WHERE session_id=? AND status='ACTIVE'
                """,
                                    Integer.class,
                                    initial.sessionId()))
                    .isEqualTo(1);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_refresh_token
                WHERE session_id=? AND status='ROTATED'
                """,
                                    Integer.class,
                                    initial.sessionId()))
                    .isZero();
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_refresh_token WHERE session_id=?
                """,
                                    Integer.class,
                                    initial.sessionId()))
                    .isEqualTo(1);
            assertThat(humanTokens.validate(initial.accessToken()).humanNodeId()).isNotNull();
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_refresh_token_audit_event DROP CONSTRAINT ck_test_reject_human_refresh_rotate");
        }
    }

    @Test
    void refreshTokenRevocationRollsBackWhenTokenAuditInsertFails() {
        humans.create(
                "Token Revoke Audit Human",
                "token-revoke-audit@example.com",
                "a-strong-password-123");
        var issued =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "token-revoke-audit@example.com", "a-strong-password-123"));
        var context = humanTokens.validate(issued.accessToken());
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_refresh_token_audit_event
            ADD CONSTRAINT ck_test_reject_human_refresh_revoke
            CHECK (operation <> 'REVOKE') NOT VALID
            """);
        try {
            assertThatThrownBy(() -> humanTokens.revokeSession(context))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_auth_human_session WHERE id=?
                """,
                                    String.class,
                                    issued.sessionId()))
                    .isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_auth_human_refresh_token WHERE session_id=?
                """,
                                    String.class,
                                    issued.sessionId()))
                    .isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_session_audit_event
                WHERE session_id=? AND operation='REVOKE'
                """,
                                    Integer.class,
                                    issued.sessionId()))
                    .isZero();
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_refresh_token_audit_event DROP CONSTRAINT ck_test_reject_human_refresh_revoke");
        }
    }

    @Test
    void refreshReuseTokenAuditFailureRollsBackSessionAndTokenFamily() {
        humans.create(
                "Refresh Reuse Token Audit Human",
                "refresh-reuse-token-audit@example.com",
                "a-strong-password-123");
        var initial =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "refresh-reuse-token-audit@example.com", "a-strong-password-123"));
        var rotated = humanTokens.refresh(initial.refreshToken());
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_refresh_token_audit_event
            ADD CONSTRAINT ck_test_reject_human_refresh_security_revoke
            CHECK (operation <> 'REVOKE') NOT VALID
            """);
        try {
            assertThatThrownBy(() -> humanTokens.refresh(initial.refreshToken()))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT status FROM fw_auth_human_session WHERE id=?
                """,
                                    String.class,
                                    initial.sessionId()))
                    .isEqualTo("ACTIVE");
            assertThat(humanTokens.validate(rotated.accessToken()).humanNodeId()).isNotNull();
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_refresh_token
                WHERE session_id=? AND status='ACTIVE'
                """,
                                    Integer.class,
                                    initial.sessionId()))
                    .isEqualTo(1);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_session_audit_event
                WHERE session_id=? AND operation='REVOKE'
                """,
                                    Integer.class,
                                    initial.sessionId()))
                    .isZero();
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_refresh_token_audit_event DROP CONSTRAINT ck_test_reject_human_refresh_security_revoke");
        }
    }

    @Test
    void credentialLockAndUnlockAreRecordedAsPolicyTransitions() {
        var created =
                humans.create(
                        "Credential Lock Human",
                        "credential-lock@example.com",
                        "a-strong-password-123");
        for (int attempt = 0; attempt < 10; attempt++) {
            assertThatThrownBy(
                            () ->
                                    humans.authenticatePassword(
                                            "credential-lock@example.com", "wrong-password"))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        }
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_credential_audit_event
            WHERE credential_id=? AND operation='LOCK'
              AND actor_type='SYSTEM' AND actor_system_code='HUMAN_AUTHENTICATION_POLICY'
              AND before_failed_attempts=9 AND after_failed_attempts=10
              AND before_locked_until IS NULL AND after_locked_until > occurred_at
              AND reason_code='FAILED_ATTEMPTS_THRESHOLD_REACHED'
            """,
                                Integer.class,
                                created.credentialId()))
                .isEqualTo(1);

        jdbc.update(
                """
            UPDATE fw_auth_human_credential SET locked_until=CURRENT_TIMESTAMP - INTERVAL '1 second'
            WHERE id=?
            """,
                created.credentialId());
        humans.authenticatePassword("credential-lock@example.com", "a-strong-password-123");
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_credential_audit_event
            WHERE credential_id=? AND operation='UNLOCK'
              AND actor_type='SYSTEM' AND actor_system_code='HUMAN_AUTHENTICATION_POLICY'
              AND before_failed_attempts=10 AND after_failed_attempts=0
              AND before_locked_until <= occurred_at AND after_locked_until IS NULL
              AND reason_code='SUCCESSFUL_AUTHENTICATION_AFTER_LOCK_EXPIRY'
            """,
                                Integer.class,
                                created.credentialId()))
                .isEqualTo(1);
    }

    @Test
    void credentialCreateRollsBackWhenAuditInsertFails() {
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_credential_audit_event
            ADD CONSTRAINT ck_test_reject_human_credential_create
            CHECK (operation <> 'CREATE') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    humans.create(
                                            "Credential Create Audit Failure",
                                            "credential-create-audit-failure@example.com",
                                            "a-strong-password-123"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_credential
                WHERE normalized_identifier='credential-create-audit-failure@example.com'
                """,
                                    Integer.class))
                    .isZero();
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_node WHERE name='Credential Create Audit Failure'
                """,
                                    Integer.class))
                    .isZero();
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_credential_audit_event DROP CONSTRAINT ck_test_reject_human_credential_create");
        }
    }

    @Test
    void credentialLockRollsBackWhenAuditInsertFails() {
        var created =
                humans.create(
                        "Credential Lock Audit Failure",
                        "credential-lock-audit-failure@example.com",
                        "a-strong-password-123");
        for (int attempt = 0; attempt < 9; attempt++) {
            assertThatThrownBy(
                            () ->
                                    humans.authenticatePassword(
                                            "credential-lock-audit-failure@example.com",
                                            "wrong-password"))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        }
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_credential_audit_event
            ADD CONSTRAINT ck_test_reject_human_credential_lock
            CHECK (operation <> 'LOCK') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    humans.authenticatePassword(
                                            "credential-lock-audit-failure@example.com",
                                            "wrong-password"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT failed_attempts FROM fw_auth_human_credential WHERE id=?
                """,
                                    Integer.class,
                                    created.credentialId()))
                    .isEqualTo(9);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT locked_until FROM fw_auth_human_credential WHERE id=?
                """,
                                    java.time.OffsetDateTime.class,
                                    created.credentialId()))
                    .isNull();
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_credential_audit_event
                WHERE credential_id=? AND operation='LOCK'
                """,
                                    Integer.class,
                                    created.credentialId()))
                    .isZero();
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_credential_audit_event DROP CONSTRAINT ck_test_reject_human_credential_lock");
        }
    }

    @Test
    void credentialUnlockRollsBackWhenAuditInsertFails() {
        var created =
                humans.create(
                        "Credential Unlock Audit Failure",
                        "credential-unlock-audit-failure@example.com",
                        "a-strong-password-123");
        for (int attempt = 0; attempt < 10; attempt++) {
            assertThatThrownBy(
                            () ->
                                    humans.authenticatePassword(
                                            "credential-unlock-audit-failure@example.com",
                                            "wrong-password"))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        }
        jdbc.update(
                """
            UPDATE fw_auth_human_credential SET locked_until=CURRENT_TIMESTAMP - INTERVAL '1 second'
            WHERE id=?
            """,
                created.credentialId());
        jdbc.execute(
                """
            ALTER TABLE fw_auth_human_credential_audit_event
            ADD CONSTRAINT ck_test_reject_human_credential_unlock
            CHECK (operation <> 'UNLOCK') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    humans.authenticatePassword(
                                            "credential-unlock-audit-failure@example.com",
                                            "a-strong-password-123"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT failed_attempts FROM fw_auth_human_credential WHERE id=?
                """,
                                    Integer.class,
                                    created.credentialId()))
                    .isEqualTo(10);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT locked_until FROM fw_auth_human_credential WHERE id=?
                """,
                                    java.time.OffsetDateTime.class,
                                    created.credentialId()))
                    .isNotNull();
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_credential_audit_event
                WHERE credential_id=? AND operation='UNLOCK'
                """,
                                    Integer.class,
                                    created.credentialId()))
                    .isZero();
        } finally {
            jdbc.execute(
                    "ALTER TABLE fw_auth_human_credential_audit_event DROP CONSTRAINT ck_test_reject_human_credential_unlock");
        }
    }

    @Test
    void sessionCreationRejectsStaleCredentialAndIdentityPrincipal() {
        var credentialIdentity =
                humans.create(
                        "Stale Credential",
                        "stale-credential@example.com",
                        "a-strong-password-123");
        var credentialPrincipal =
                humans.authenticatePassword(
                        "stale-credential@example.com", "a-strong-password-123");
        jdbc.update(
                """
            UPDATE fw_auth_human_credential SET revision=revision+1 WHERE id=?
            """,
                credentialIdentity.credentialId());
        assertThatThrownBy(() -> humanTokens.issue(credentialPrincipal))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_session WHERE human_identity_node_id=?
            """,
                                Integer.class,
                                credentialIdentity.humanIdentityNodeId()))
                .isZero();

        var identity =
                humans.create(
                        "Stale Identity", "stale-identity@example.com", "a-strong-password-123");
        var identityPrincipal =
                humans.authenticatePassword("stale-identity@example.com", "a-strong-password-123");
        jdbc.update(
                "UPDATE fw_node SET revision=revision+1 WHERE id=?",
                identity.humanIdentityNodeId());
        assertThatThrownBy(() -> humanTokens.issue(identityPrincipal))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_session WHERE human_identity_node_id=?
            """,
                                Integer.class,
                                identity.humanIdentityNodeId()))
                .isZero();
    }

    @Test
    void sessionCreationRejectsPrincipalWhenCredentialIsLockedAfterAuthentication() {
        var identity =
                humans.create(
                        "Locked Before Session",
                        "locked-before-session@example.com",
                        "a-strong-password-123");
        var principal =
                humans.authenticatePassword(
                        "locked-before-session@example.com", "a-strong-password-123");
        for (int attempt = 0; attempt < 10; attempt++) {
            assertThatThrownBy(
                            () ->
                                    humans.authenticatePassword(
                                            "locked-before-session@example.com", "wrong-password"))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        }

        assertThatThrownBy(() -> humanTokens.issue(principal))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_session WHERE human_identity_node_id=?
            """,
                                Integer.class,
                                identity.humanIdentityNodeId()))
                .isZero();
    }

    @Test
    void refreshTokenIsBoundToCredentialAndIdentityRevisions() {
        var credentialBound =
                humans.create("Refresh Human", "refresh2@example.com", "a-strong-password-123");
        var credentialIssued =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "refresh2@example.com", "a-strong-password-123"));
        jdbc.update(
                """
            UPDATE fw_auth_human_credential SET status='SUSPENDED', revision=revision+1
            WHERE id=?
            """,
                credentialBound.credentialId());
        assertThatThrownBy(() -> humanTokens.refresh(credentialIssued.refreshToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        var identityBound =
                humans.create("Refresh Identity", "refresh3@example.com", "a-strong-password-123");
        var identityIssued =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "refresh3@example.com", "a-strong-password-123"));
        jdbc.update(
                "UPDATE fw_node SET revision=revision+1 WHERE id=?",
                identityBound.humanIdentityNodeId());
        assertThatThrownBy(() -> humanTokens.refresh(identityIssued.refreshToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
}
