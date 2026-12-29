package io.framework.core.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.testing.PostgresTestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.core.io.ClassPathResource;

class OAuthGrantBindingMigrationPostgresTest {
    private static final UUID CLIENT_A = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID CLIENT_B = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID HUMAN_A = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final UUID HUMAN_B = UUID.fromString("00000000-0000-4000-8000-000000000004");
    private static final UUID SESSION_A = UUID.fromString("00000000-0000-4000-8000-000000000005");
    private static final UUID SESSION_B = UUID.fromString("00000000-0000-4000-8000-000000000006");
    private static final UUID GRANT_A = UUID.fromString("00000000-0000-4000-8000-000000000007");
    private static final String RESOURCE_A = "https://a.example/mcp";
    private static final String RESOURCE_B = "https://b.example/mcp";

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("oauth_binding");

    private String migration;

    @BeforeEach
    void setUp() throws Exception {
        try (var input =
                new ClassPathResource("db/migration/V36__oauth_grant_binding_constraints.sql")
                        .getInputStream()) {
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_refresh_token");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_access_token");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_authorization_code");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_grant");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_client");
            statement.execute(
                    """
                CREATE TABLE fw_auth_oauth_client (
                    client_id VARCHAR(96) PRIMARY KEY
                )
                """);
            statement.execute(
                    """
                CREATE TABLE fw_auth_oauth_grant (
                    id UUID PRIMARY KEY,
                    client_id VARCHAR(96) NOT NULL REFERENCES fw_auth_oauth_client(client_id),
                    human_node_id UUID NOT NULL,
                    human_session_id UUID NOT NULL,
                    resource_uri VARCHAR(2048) NOT NULL
                )
                """);
            statement.execute(
                    """
                CREATE TABLE fw_auth_oauth_authorization_code (
                    grant_id UUID NOT NULL REFERENCES fw_auth_oauth_grant(id),
                    client_id VARCHAR(96) NOT NULL REFERENCES fw_auth_oauth_client(client_id),
                    resource_uri VARCHAR(2048) NOT NULL
                )
                """);
            statement.execute(
                    """
                CREATE TABLE fw_auth_oauth_access_token (
                    grant_id UUID NOT NULL REFERENCES fw_auth_oauth_grant(id),
                    client_id VARCHAR(96) NOT NULL REFERENCES fw_auth_oauth_client(client_id),
                    human_node_id UUID NOT NULL,
                    human_session_id UUID NOT NULL,
                    resource_uri VARCHAR(2048) NOT NULL
                )
                """);
            statement.execute(
                    """
                CREATE TABLE fw_auth_oauth_refresh_token (
                    grant_id UUID NOT NULL REFERENCES fw_auth_oauth_grant(id),
                    client_id VARCHAR(96) NOT NULL REFERENCES fw_auth_oauth_client(client_id),
                    human_node_id UUID NOT NULL,
                    human_session_id UUID NOT NULL
                )
                """);
            statement.execute(
                    "INSERT INTO fw_auth_oauth_client(client_id) VALUES ('client-a'),('client-b')");
            statement.execute(
                    """
                INSERT INTO fw_auth_oauth_grant(id,client_id,human_node_id,human_session_id,resource_uri)
                VALUES ('%s','client-a','%s','%s','%s')
                """
                            .formatted(GRANT_A, HUMAN_A, SESSION_A, RESOURCE_A));
        }
        executeMigration();
    }

    @Test
    void acceptsCredentialRowsBoundToTheirGrant() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute(
                    """
                INSERT INTO fw_auth_oauth_authorization_code(grant_id,client_id,resource_uri)
                VALUES ('%s','client-a','%s')
                """
                            .formatted(GRANT_A, RESOURCE_A));
            statement.execute(
                    """
                INSERT INTO fw_auth_oauth_access_token
                    (grant_id,client_id,human_node_id,human_session_id,resource_uri)
                VALUES ('%s','client-a','%s','%s','%s')
                """
                            .formatted(GRANT_A, HUMAN_A, SESSION_A, RESOURCE_A));
            statement.execute(
                    """
                INSERT INTO fw_auth_oauth_refresh_token
                    (grant_id,client_id,human_node_id,human_session_id)
                VALUES ('%s','client-a','%s','%s')
                """
                            .formatted(GRANT_A, HUMAN_A, SESSION_A));
        }
    }

    @Test
    void rejectsAuthorizationCodeBoundToAnotherClientOrResource() {
        assertForeignKeyViolation(
                """
            INSERT INTO fw_auth_oauth_authorization_code(grant_id,client_id,resource_uri)
            VALUES ('%s','client-b','%s')
            """
                        .formatted(GRANT_A, RESOURCE_A));
        assertForeignKeyViolation(
                """
            INSERT INTO fw_auth_oauth_authorization_code(grant_id,client_id,resource_uri)
            VALUES ('%s','client-a','%s')
            """
                        .formatted(GRANT_A, RESOURCE_B));
    }

    @Test
    void rejectsAccessTokenBoundToAnotherHumanSessionOrResource() {
        assertForeignKeyViolation(
                """
            INSERT INTO fw_auth_oauth_access_token
                (grant_id,client_id,human_node_id,human_session_id,resource_uri)
            VALUES ('%s','client-a','%s','%s','%s')
            """
                        .formatted(GRANT_A, HUMAN_B, SESSION_A, RESOURCE_A));
        assertForeignKeyViolation(
                """
            INSERT INTO fw_auth_oauth_access_token
                (grant_id,client_id,human_node_id,human_session_id,resource_uri)
            VALUES ('%s','client-a','%s','%s','%s')
            """
                        .formatted(GRANT_A, HUMAN_A, SESSION_B, RESOURCE_A));
        assertForeignKeyViolation(
                """
            INSERT INTO fw_auth_oauth_access_token
                (grant_id,client_id,human_node_id,human_session_id,resource_uri)
            VALUES ('%s','client-a','%s','%s','%s')
            """
                        .formatted(GRANT_A, HUMAN_A, SESSION_A, RESOURCE_B));
    }

    @Test
    void rejectsRefreshTokenBoundToAnotherClientOrHumanSession() {
        assertForeignKeyViolation(
                """
            INSERT INTO fw_auth_oauth_refresh_token
                (grant_id,client_id,human_node_id,human_session_id)
            VALUES ('%s','client-b','%s','%s')
            """
                        .formatted(GRANT_A, HUMAN_A, SESSION_A));
        assertForeignKeyViolation(
                """
            INSERT INTO fw_auth_oauth_refresh_token
                (grant_id,client_id,human_node_id,human_session_id)
            VALUES ('%s','client-a','%s','%s')
            """
                        .formatted(GRANT_A, HUMAN_A, SESSION_B));
    }

    private void assertForeignKeyViolation(String sql) {
        assertThatThrownBy(
                        () -> {
                            try (Connection connection = connection();
                                    var statement = connection.createStatement()) {
                                statement.execute(sql);
                            }
                        })
                .isInstanceOf(SQLException.class)
                .satisfies(
                        exception ->
                                assertThat(((SQLException) exception).getSQLState())
                                        .isEqualTo("23503"));
    }

    private void executeMigration() throws SQLException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute(migration);
            }
            connection.commit();
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
