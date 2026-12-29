package io.framework.core.authorization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.testing.PostgresTestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.core.io.ClassPathResource;

class AppAuthorizationReviewMigrationPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("app_review_migration");

    private String migration;

    @BeforeEach
    void setUp() throws Exception {
        try (var input =
                new ClassPathResource("db/migration/V29__create_app_action_request_review.sql")
                        .getInputStream()) {
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_app_action_request_review");
            statement.execute("DROP TABLE IF EXISTS fw_node_relation");
            statement.execute("DROP TABLE IF EXISTS fw_node");
            statement.execute("CREATE TABLE fw_node (id UUID PRIMARY KEY)");
            statement.execute(
                    """
                CREATE TABLE fw_node_relation (
                    id UUID PRIMARY KEY REFERENCES fw_node(id)
                )
                """);
            statement.execute(
                    "INSERT INTO fw_node(id) VALUES ('00000000-0000-4000-8000-000000000001')");
            statement.execute(
                    "INSERT INTO fw_node(id) VALUES ('00000000-0000-4000-8000-000000000002')");
            statement.execute(
                    "INSERT INTO fw_node(id) VALUES ('00000000-0000-4000-8000-000000000003')");
            statement.execute(
                    "INSERT INTO fw_node(id) VALUES ('00000000-0000-4000-8000-000000000004')");
            statement.execute(
                    "INSERT INTO fw_node_relation(id) VALUES ('00000000-0000-4000-8000-000000000001')");
            statement.execute(
                    "INSERT INTO fw_node_relation(id) VALUES ('00000000-0000-4000-8000-000000000002')");
        }
        executeMigration();
    }

    @Test
    void acceptsApprovedDecisionOnlyWithGrantAndRejectedDecisionWithoutGrant() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute(
                    """
                INSERT INTO fw_app_action_request_review
                    (request_relation_id,decision,reviewed_by_human_node_id,grant_relation_id,reviewed_at)
                VALUES
                    ('00000000-0000-4000-8000-000000000001','APPROVED',
                     '00000000-0000-4000-8000-000000000003',
                     '00000000-0000-4000-8000-000000000002',CURRENT_TIMESTAMP),
                    ('00000000-0000-4000-8000-000000000002','REJECTED',
                     '00000000-0000-4000-8000-000000000004',NULL,CURRENT_TIMESTAMP)
                """);
        }
        try (Connection connection = connection();
                var statement = connection.createStatement();
                var result =
                        statement.executeQuery(
                                "SELECT count(*) FROM fw_app_action_request_review")) {
            result.next();
            assertThat(result.getInt(1)).isEqualTo(2);
        }
    }

    @Test
    void rejectsApprovedDecisionWithoutGrant() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute(
                    """
                INSERT INTO fw_app_action_request_review
                    (request_relation_id,decision,reviewed_by_human_node_id,grant_relation_id,reviewed_at)
                VALUES ('00000000-0000-4000-8000-000000000001','APPROVED',
                        '00000000-0000-4000-8000-000000000003',NULL,CURRENT_TIMESTAMP)
                """);
        } catch (SQLException exception) {
            assertThat(exception.getSQLState()).isEqualTo("23514");
            return;
        }
        throw new AssertionError(
                "Expected APPROVED decision without a grant to violate its check constraint");
    }

    @Test
    void allowsOnlyOneReviewDecisionPerRequest() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute(
                    """
                INSERT INTO fw_app_action_request_review
                    (request_relation_id,decision,reviewed_by_human_node_id,grant_relation_id,reviewed_at)
                VALUES ('00000000-0000-4000-8000-000000000001','APPROVED',
                        '00000000-0000-4000-8000-000000000003',
                        '00000000-0000-4000-8000-000000000002',CURRENT_TIMESTAMP)
                """);
        }
        assertThatThrownBy(
                        () -> {
                            try (Connection connection = connection();
                                    var statement = connection.createStatement()) {
                                statement.execute(
                                        """
                    INSERT INTO fw_app_action_request_review
                        (request_relation_id,decision,reviewed_by_human_node_id,grant_relation_id,reviewed_at)
                    VALUES ('00000000-0000-4000-8000-000000000001','REJECTED',
                            '00000000-0000-4000-8000-000000000004',NULL,CURRENT_TIMESTAMP)
                    """);
                            }
                        })
                .isInstanceOf(SQLException.class);
    }

    @Test
    void rejectsBlankReviewReason() throws Exception {
        assertThatThrownBy(
                        () -> {
                            try (Connection connection = connection();
                                    var statement = connection.createStatement()) {
                                statement.execute(
                                        """
                    INSERT INTO fw_app_action_request_review
                        (request_relation_id,decision,reviewed_by_human_node_id,
                         decision_reason,grant_relation_id,reviewed_at)
                    VALUES ('00000000-0000-4000-8000-000000000001','REJECTED',
                            '00000000-0000-4000-8000-000000000003','   ',NULL,CURRENT_TIMESTAMP)
                    """);
                            }
                        })
                .isInstanceOf(SQLException.class);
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
