package io.framework.core.node;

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

class NodeRelationSelfPolicyMigrationPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("relation_self_policy");

    private String migration;

    @BeforeEach
    void setUp() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_node_relation");
            statement.execute(
                    """
                CREATE TABLE fw_node_relation (
                    id UUID PRIMARY KEY,
                    source_node_id UUID NOT NULL,
                    target_node_id UUID NOT NULL,
                    CONSTRAINT ck_fw_node_relation_distinct_nodes
                        CHECK (source_node_id <> target_node_id)
                )
                """);
        }
        try (var input =
                new org.springframework.core.io.ClassPathResource(
                                "db/migration/V18__persist_relation_self_policy.sql")
                        .getInputStream()) {
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void preservesExistingNonSelfRowsAndAllowsOnlyExplicitSelfPolicy() throws Exception {
        UUID source = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        UUID legacyRelation = UUID.randomUUID();
        insert(legacyRelation, source, target, null);

        executeMigration();

        assertThat(readAllowSelf(legacyRelation)).isFalse();
        insert(UUID.randomUUID(), source, source, true);
        assertThatThrownBy(() -> insert(UUID.randomUUID(), source, source, false))
                .isInstanceOf(SQLException.class);
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private void insert(UUID id, UUID source, UUID target, Boolean allowSelf) throws SQLException {
        String sql =
                allowSelf == null
                        ? "INSERT INTO fw_node_relation(id,source_node_id,target_node_id) VALUES (?,?,?)"
                        : "INSERT INTO fw_node_relation(id,source_node_id,target_node_id,allow_self) VALUES (?,?,?,?)";
        try (Connection connection = connection();
                var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            statement.setObject(2, source);
            statement.setObject(3, target);
            if (allowSelf != null) statement.setBoolean(4, allowSelf);
            statement.executeUpdate();
        }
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

    private boolean readAllowSelf(UUID id) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "SELECT allow_self FROM fw_node_relation WHERE id=?")) {
            statement.setObject(1, id);
            try (var result = statement.executeQuery()) {
                result.next();
                return result.getBoolean(1);
            }
        }
    }
}
