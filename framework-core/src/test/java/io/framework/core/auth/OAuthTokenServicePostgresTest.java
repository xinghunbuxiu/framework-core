package io.framework.core.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class OAuthTokenServicePostgresTest {
    private static final String CLIENT_ID = "client-a";
    private static final String RESOURCE = "https://a.example/mcp";
    private static final String REDIRECT = "https://client.example/callback";
    private static final String VERIFIER = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ012";
    private static final UUID HUMAN_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID SESSION_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID GRANT_ID = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final UUID CODE_ID = UUID.fromString("00000000-0000-4000-8000-000000000004");
    private static final String RAW_CODE = "authorization-code-for-test";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("oauth_token_service")
        .withUsername("framework")
        .withPassword("framework");

    private Connection connection;
    private DSLContext dsl;
    private OAuthTokenService tokens;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        connection.setAutoCommit(true);
        dsl = DSL.using(connection, SQLDialect.POSTGRES);

        try (var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_pending_authorization CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_refresh_token CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_access_token CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_authorization_code CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_grant CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_client CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_human_session CASCADE");
            statement.execute("""
                CREATE TABLE fw_auth_human_session (
                    id UUID PRIMARY KEY,
                    human_identity_node_id UUID NOT NULL,
                    status VARCHAR(16) NOT NULL,
                    expires_at TIMESTAMPTZ NOT NULL
                )
                """);
        }
        executeMigration("V34__oauth_client_registry.sql");
        executeMigration("V35__oauth_grants_and_tokens.sql");
        executeMigration("V36__oauth_grant_binding_constraints.sql");
        executeMigration("V37__oauth_pending_authorization.sql");

        try (var statement = connection.createStatement()) {
            statement.execute("""
                INSERT INTO fw_auth_oauth_client
                  (id,client_id,client_name,client_type,token_endpoint_auth_method,
                   redirect_uris,grant_types,response_types,allowed_scopes,allowed_resources,
                   created_by_human_node_id)
                VALUES ('00000000-0000-4000-8000-000000000010','client-a','Client A','PUBLIC','none',
                   '["https://client.example/callback"]'::jsonb,
                   '["authorization_code","refresh_token"]'::jsonb,
                   '["code"]'::jsonb,'["mcp:tools"]'::jsonb,
                   '["https://a.example/mcp"]'::jsonb,
                   '00000000-0000-4000-8000-000000000001')
                """);
            statement.execute("""
                INSERT INTO fw_auth_human_session(id,human_identity_node_id,status,expires_at)
                VALUES ('%s','%s','ACTIVE',CURRENT_TIMESTAMP + INTERVAL '30 days')
                """.formatted(SESSION_ID, HUMAN_ID));
            statement.execute("""
                INSERT INTO fw_auth_oauth_grant
                  (id,client_id,human_node_id,human_session_id,resource_uri,scopes,status,expires_at)
                VALUES ('%s','client-a','%s','%s','%s','["mcp:tools"]'::jsonb,
                        'ACTIVE',CURRENT_TIMESTAMP + INTERVAL '30 days')
                """.formatted(GRANT_ID, HUMAN_ID, SESSION_ID, RESOURCE));
            statement.execute("""
                INSERT INTO fw_auth_oauth_authorization_code
                  (id,code_hash,grant_id,client_id,redirect_uri,code_challenge,
                   code_challenge_method,resource_uri,scopes,expires_at)
                VALUES ('%s','%s','%s','client-a','%s','%s','S256','%s',
                        '["mcp:tools"]'::jsonb,CURRENT_TIMESTAMP + INTERVAL '60 seconds')
                """.formatted(CODE_ID, hash(RAW_CODE), GRANT_ID, REDIRECT, challenge(VERIFIER), RESOURCE));
        }

        ObjectMapper mapper = new ObjectMapper();
        OAuthClientService clients = new OAuthClientService(dsl, mapper);
        tokens = new OAuthTokenService(dsl, clients, mapper);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (connection != null) connection.close();
    }

    @Test
    void exchangesCodeAndRotatesRefreshTokenWithoutPersistingBearerValues() throws Exception {
        var first = tokens.exchangeAuthorizationCode(new OAuthTokenService.TokenRequest(
            "authorization_code", CLIENT_ID, RAW_CODE, REDIRECT, VERIFIER, null, RESOURCE), null);

        assertThat(first.accessToken()).isNotBlank();
        assertThat(first.refreshToken()).isNotBlank();
        assertThat(first.scope()).isEqualTo("mcp:tools");
        assertThat(first.resource()).isEqualTo(RESOURCE);
        assertThat(tokens.introspect(first.accessToken(), RESOURCE).active()).isTrue();
        assertThat(tokens.introspect(first.accessToken(), "https://b.example/mcp").active()).isFalse();
        assertThat(dsl.fetchExists(dsl.selectOne().from("fw_auth_oauth_access_token")
            .where(org.jooq.impl.DSL.field("token_hash").eq(hash(first.accessToken()))))).isTrue();
        assertThat(dsl.fetchExists(dsl.selectOne().from("fw_auth_oauth_access_token")
            .where(org.jooq.impl.DSL.field("token_hash").eq(first.accessToken())))).isFalse();

        var second = tokens.refresh(new OAuthTokenService.TokenRequest(
            "refresh_token", CLIENT_ID, null, null, null, first.refreshToken(), RESOURCE), null);
        assertThat(second.accessToken()).isNotEqualTo(first.accessToken());
        assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());
        assertThat(dsl.fetchExists(dsl.selectOne().from("fw_auth_oauth_refresh_token")
            .where(org.jooq.impl.DSL.field("token_hash").eq(hash(second.refreshToken()))))).isTrue();

        assertThatThrownBy(() -> tokens.refresh(new OAuthTokenService.TokenRequest(
            "refresh_token", CLIENT_ID, null, null, null, first.refreshToken(), RESOURCE), null))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(dsl.fetchOne("""
            SELECT status FROM fw_auth_oauth_grant WHERE id=?
            """, GRANT_ID).get("status", String.class)).isEqualTo("REVOKED");
        assertThat(tokens.introspect(second.accessToken(), RESOURCE).active()).isFalse();
    }

    @Test
    void rejectsWrongResourceAndWrongPkceWithoutConsumingCode() throws Exception {
        assertThatThrownBy(() -> tokens.exchangeAuthorizationCode(new OAuthTokenService.TokenRequest(
            "authorization_code", CLIENT_ID, RAW_CODE, REDIRECT, VERIFIER, null,
            "https://b.example/mcp"), null)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> tokens.exchangeAuthorizationCode(new OAuthTokenService.TokenRequest(
            "authorization_code", CLIENT_ID, RAW_CODE, REDIRECT, "z".repeat(43), null, RESOURCE), null))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(dsl.fetchOne("""
            SELECT consumed_at FROM fw_auth_oauth_authorization_code WHERE id=?
            """, CODE_ID).get("consumed_at")).isNull();
    }

    private void executeMigration(String file) throws Exception {
        try (var input = new ClassPathResource("db/migration/" + file).getInputStream();
             var statement = connection.createStatement()) {
            statement.execute(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static String challenge(String verifier) throws Exception {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    }

    private static String hash(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
