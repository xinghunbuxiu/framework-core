package io.framework.core.auth;

import static io.framework.core.node.PlatformBootstrap.PLATFORM_NODE_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.auth.internal.AuthNaturalExpiryService;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.auth.internal.human.HumanTokenService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.node.PlatformBootstrap;
import io.framework.testing.PostgresTestDatabase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(classes = FrameworkCoreApplication.class)
class AuthNaturalExpiryPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("framework_auth_expiry");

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
    @Autowired HumanTokenService humanTokens;
    @Autowired AuthNaturalExpiryService naturalExpiry;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        jdbc.update("DELETE FROM fw_auth_oauth_grant_audit_event");
        jdbc.update("DELETE FROM fw_auth_oauth_refresh_token");
        jdbc.update("DELETE FROM fw_auth_oauth_access_token");
        jdbc.update("DELETE FROM fw_auth_oauth_authorization_code");
        jdbc.update("DELETE FROM fw_auth_oauth_grant");
        jdbc.update("DELETE FROM fw_auth_human_session_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_refresh_token_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_refresh_token");
        jdbc.update("DELETE FROM fw_auth_human_session");
        jdbc.update("DELETE FROM fw_auth_human_credential_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_credential");
    }

    @Test
    void scheduledNaturalExpiryPersistsSessionAndRefreshExpiredWithAudit() {
        var created =
                humans.create(
                        "Expiry Human", "natural-expiry@example.com", "a-strong-password-123");
        var issued =
                humanTokens.issue(
                        humans.authenticatePassword(
                                "natural-expiry@example.com", "a-strong-password-123"));
        UUID sessionId =
                jdbc.queryForObject(
                        """
            SELECT id FROM fw_auth_human_session
            WHERE human_identity_node_id=? AND status='ACTIVE'
            """,
                        UUID.class,
                        created.humanIdentityNodeId());
        assertThat(sessionId).isNotNull();

        jdbc.update(
                """
            UPDATE fw_auth_human_session
            SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 second'
            WHERE id=?
            """,
                sessionId);
        jdbc.update(
                """
            UPDATE fw_auth_human_refresh_token
            SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 second'
            WHERE session_id=?
            """,
                sessionId);

        assertThatThrownBy(() -> humanTokens.validate(issued.accessToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM fw_auth_human_session WHERE id=?",
                                String.class,
                                sessionId))
                .isEqualTo("ACTIVE");

        assertThat(naturalExpiry.expireDue()).isEqualTo(1);

        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM fw_auth_human_session WHERE id=?",
                                String.class,
                                sessionId))
                .isEqualTo("EXPIRED");
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT status FROM fw_auth_human_refresh_token WHERE session_id=?
            """,
                                String.class,
                                sessionId))
                .isEqualTo("EXPIRED");
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_session_audit_event
            WHERE session_id=? AND operation='EXPIRE' AND actor_type='SYSTEM'
              AND actor_system_code='AUTH_NATURAL_EXPIRY'
              AND before_status='ACTIVE' AND after_status='EXPIRED'
              AND reason_code='SESSION_EXPIRED'
            """,
                                Integer.class,
                                sessionId))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_human_refresh_token_audit_event
            WHERE session_id=? AND operation='EXPIRE' AND actor_type='SYSTEM'
              AND actor_system_code='AUTH_NATURAL_EXPIRY'
              AND before_status='ACTIVE' AND after_status='EXPIRED'
              AND reason_code='REFRESH_TOKEN_EXPIRED'
            """,
                                Integer.class,
                                sessionId))
                .isEqualTo(1);
        assertThatThrownBy(() -> humanTokens.refresh(issued.refreshToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(naturalExpiry.expireDue()).isEqualTo(0);
    }

    @Test
    void expireDueGrantsPersistsExpiredWithoutRevokedAt() {
        var created =
                humans.create(
                        "Grant Expiry Human", "grant-expiry@example.com", "a-strong-password-123");
        humanTokens.issue(
                humans.authenticatePassword("grant-expiry@example.com", "a-strong-password-123"));
        UUID sessionId =
                jdbc.queryForObject(
                        """
            SELECT id FROM fw_auth_human_session
            WHERE human_identity_node_id=? AND status='ACTIVE'
            """,
                        UUID.class,
                        created.humanIdentityNodeId());

        ensureOauthClient("expiry-client");
        UUID grantId = UUID.randomUUID();
        jdbc.update(
                """
            INSERT INTO fw_auth_oauth_grant(
                id, client_id, human_node_id, human_session_id, resource_uri, scopes,
                status, created_at, expires_at)
            VALUES (?, 'expiry-client', ?, ?, 'https://framework.example.test/gate',
                '["mcp:tools"]'::jsonb, 'ACTIVE',
                CURRENT_TIMESTAMP - INTERVAL '2 hours',
                CURRENT_TIMESTAMP - INTERVAL '1 second')
            """,
                grantId,
                created.humanIdentityNodeId(),
                sessionId);

        assertThat(naturalExpiry.expireDue()).isEqualTo(0);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM fw_auth_oauth_grant WHERE id=?",
                                String.class,
                                grantId))
                .isEqualTo("EXPIRED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT revoked_at FROM fw_auth_oauth_grant WHERE id=?",
                                java.time.OffsetDateTime.class,
                                grantId))
                .isNull();
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_auth_oauth_grant_audit_event
            WHERE grant_id=? AND operation='EXPIRE' AND actor_type='SYSTEM'
              AND actor_system_code='AUTH_NATURAL_EXPIRY'
              AND before_status='ACTIVE' AND after_status='EXPIRED'
              AND reason_code='GRANT_EXPIRED'
            """,
                                Integer.class,
                                grantId))
                .isEqualTo(1);
    }

    private void ensureOauthClient(String clientId) {
        Integer count =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM fw_auth_oauth_client WHERE client_id=?",
                        Integer.class,
                        clientId);
        if (count != null && count > 0) return;
        jdbc.update(
                """
            INSERT INTO fw_auth_oauth_client(
                id, client_id, client_name, client_type, token_endpoint_auth_method,
                redirect_uris, grant_types, response_types, allowed_scopes, allowed_resources,
                created_by_node_id)
            VALUES (?, ?, 'Expiry Test Client', 'PUBLIC', 'none',
                '["https://example.test/callback"]'::jsonb,
                '["authorization_code","refresh_token"]'::jsonb,
                '["code"]'::jsonb, '["mcp:tools"]'::jsonb,
                '["https://framework.example.test/gate"]'::jsonb,
                ?)
            """,
                UUID.randomUUID(),
                clientId,
                PLATFORM_NODE_ID);
    }
}
