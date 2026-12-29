package io.framework.core.auth.human;

import io.framework.auth.internal.human.DelegatedHumanAssertionService;

import io.framework.auth.internal.human.HumanSessionService;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.auth.internal.oauth.OAuthTokenService;
import io.framework.core.jooq.Tables;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * ADR-0158: prove purgeExpired deletes only expired rows under real PostgreSQL,
 * respects batch limit, and prefers oldest expires_at first.
 */
@Testcontainers
class DelegatedHumanAssertionPurgePostgresTest {

    private static final String SECRET = "delegated-assertion-purge-test-secret-32b";
    private static final String AUDIENCE = "https://framework.example.test/gate";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("delegated_assertion_purge")
        .withUsername("framework")
        .withPassword("framework");

    private Connection connection;
    private DSLContext dsl;
    private DelegatedHumanAssertionService assertions;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        connection.setAutoCommit(true);
        dsl = DSL.using(connection, SQLDialect.POSTGRES);
        try (var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_auth_gate_delegated_human_assertion CASCADE");
            // Column shape matches V50; FKs omitted — purgeExpired only filters on expires_at/id.
            statement.execute("""
                CREATE TABLE fw_auth_gate_delegated_human_assertion (
                    id UUID PRIMARY KEY,
                    jti VARCHAR(64) NOT NULL UNIQUE,
                    assertion_hash CHAR(64) NOT NULL UNIQUE,
                    audience_uri VARCHAR(2048) NOT NULL,
                    service_client_id VARCHAR(96) NOT NULL,
                    service_node_id UUID NOT NULL,
                    oauth_access_token_id UUID NOT NULL,
                    grant_id UUID NOT NULL,
                    oauth_client_id VARCHAR(96) NOT NULL,
                    human_node_id UUID NOT NULL,
                    human_session_id UUID NOT NULL,
                    human_credential_id UUID NOT NULL,
                    correlation_id UUID,
                    issued_at TIMESTAMPTZ NOT NULL,
                    expires_at TIMESTAMPTZ NOT NULL,
                    consumed_at TIMESTAMPTZ,
                    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    CONSTRAINT ck_fw_auth_gate_delegated_assertion_expiry
                      CHECK (expires_at > issued_at),
                    CONSTRAINT ck_fw_auth_gate_delegated_assertion_ttl
                      CHECK (expires_at <= issued_at + INTERVAL '60 seconds')
                )
                """);
        }
        assertions = new DelegatedHumanAssertionService(
            dsl,
            mock(HumanSessionService.class),
            mock(OAuthTokenService.class),
            new ObjectMapper(),
            SECRET,
            AUDIENCE);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (connection != null && !connection.isClosed())
            connection.close();
    }

    @Test
    void purgeExpiredRemovesOnlyPastCutoffAndRespectsLimit() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        UUID oldestExpired = insertRow(now.minusHours(3), now.minusHours(3).plusSeconds(30), null);
        UUID newerExpired = insertRow(now.minusHours(2), now.minusHours(2).plusSeconds(30), now.minusHours(2));
        UUID stillValid = insertRow(now.minusSeconds(10), now.plusSeconds(20), null);

        OffsetDateTime cutoff = now.minusHours(1);
        assertThat(assertions.purgeExpired(cutoff, 1)).isEqualTo(1);
        assertThat(exists(oldestExpired)).isFalse();
        assertThat(exists(newerExpired)).isTrue();
        assertThat(exists(stillValid)).isTrue();

        assertThat(assertions.purgeExpired(cutoff, 10)).isEqualTo(1);
        assertThat(exists(newerExpired)).isFalse();
        assertThat(exists(stillValid)).isTrue();

        assertThat(assertions.purgeExpired(cutoff, 10)).isZero();
        assertThat(exists(stillValid)).isTrue();
    }

    private UUID insertRow(OffsetDateTime issuedAt, OffsetDateTime expiresAt, OffsetDateTime consumedAt) {
        UUID id = UUID.randomUUID();
        String hex = id.toString().replace("-", "");
        var t = io.framework.auth.internal.jooq.Tables.FW_AUTH_GATE_DELEGATED_HUMAN_ASSERTION;
        dsl.insertInto(t)
            .columns(t.ID, t.JTI, t.ASSERTION_HASH, t.AUDIENCE_URI,
                t.SERVICE_CLIENT_ID, t.SERVICE_NODE_ID, t.OAUTH_ACCESS_TOKEN_ID,
                t.GRANT_ID, t.OAUTH_CLIENT_ID, t.HUMAN_NODE_ID, t.HUMAN_SESSION_ID,
                t.HUMAN_CREDENTIAL_ID, t.CORRELATION_ID, t.ISSUED_AT, t.EXPIRES_AT, t.CONSUMED_AT)
            .values(id, hex, hex + hex,
                AUDIENCE, "mcp-service", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "oauth-client", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                null, issuedAt, expiresAt, consumedAt)
            .execute();
        return id;
    }

    private boolean exists(UUID id) {
        return dsl.fetchExists(dsl.selectOne()
            .from(io.framework.auth.internal.jooq.Tables.FW_AUTH_GATE_DELEGATED_HUMAN_ASSERTION)
            .where(io.framework.auth.internal.jooq.Tables.FW_AUTH_GATE_DELEGATED_HUMAN_ASSERTION.ID.eq(id)));
    }
}
