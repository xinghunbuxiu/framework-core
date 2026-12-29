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

class NodeRelationSourceTypeMigrationPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("relation_source_type_migration");

    private String migration;

    @BeforeEach
    void setUp() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_node_relation");
            statement.execute("DROP TABLE IF EXISTS fw_node");
            statement.execute("DROP TABLE IF EXISTS fw_node_type");
            statement.execute("CREATE TABLE fw_node_type (id UUID PRIMARY KEY)");
            statement.execute(
                    """
                CREATE TABLE fw_node (
                    id UUID PRIMARY KEY,
                    type_id UUID NOT NULL REFERENCES fw_node_type(id)
                )
                """);
            statement.execute(
                    """
                CREATE TABLE fw_node_relation (
                    id UUID PRIMARY KEY,
                    source_node_id UUID NOT NULL,
                    relation_type VARCHAR(120) NOT NULL,
                    target_node_id UUID NOT NULL,
                    status VARCHAR(24) NOT NULL
                )
                """);
        }
        try (var input =
                new org.springframework.core.io.ClassPathResource(
                                "db/migration/V15__snapshot_relation_source_node_type.sql")
                        .getInputStream()) {
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void backfillsSourceNodeTypeAndAddsReferentialConstraint() throws Exception {
        UUID typeId = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID relationId = UUID.randomUUID();
        insertSource(typeId, sourceId);
        insertRelation(relationId, sourceId);

        executeMigration();

        assertThat(readSourceType(relationId)).isEqualTo(typeId);
        assertThatThrownBy(() -> updateSourceType(relationId, UUID.randomUUID()))
                .isInstanceOf(SQLException.class);
    }

    @Test
    void rejectsRelationsWhoseSourceNodeCannotBeResolved() throws Exception {
        UUID relationId = UUID.randomUUID();
        insertRelation(relationId, UUID.randomUUID());

        assertThatThrownBy(this::executeMigration).isInstanceOf(SQLException.class);
        assertThat(columnExists()).isFalse();
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private void insertSource(UUID typeId, UUID sourceId) throws SQLException {
        try (Connection connection = connection()) {
            try (var type = connection.prepareStatement("INSERT INTO fw_node_type(id) VALUES (?)");
                    var node =
                            connection.prepareStatement(
                                    "INSERT INTO fw_node(id,type_id) VALUES (?,?)")) {
                type.setObject(1, typeId);
                type.executeUpdate();
                node.setObject(1, sourceId);
                node.setObject(2, typeId);
                node.executeUpdate();
            }
        }
    }

    private void insertRelation(UUID relationId, UUID sourceId) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation(id,source_node_id,relation_type,target_node_id,status)
                 VALUES (?,?,'RELATES',?,'ACTIVE')
                 """)) {
            statement.setObject(1, relationId);
            statement.setObject(2, sourceId);
            statement.setObject(3, sourceId);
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
        } catch (SQLException exception) {
            throw exception;
        }
    }

    private UUID readSourceType(UUID relationId) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "SELECT source_node_type_id FROM fw_node_relation WHERE id=?")) {
            statement.setObject(1, relationId);
            try (var result = statement.executeQuery()) {
                result.next();
                return result.getObject(1, UUID.class);
            }
        }
    }

    private void updateSourceType(UUID relationId, UUID invalidTypeId) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "UPDATE fw_node_relation SET source_node_type_id=? WHERE id=?")) {
            statement.setObject(1, invalidTypeId);
            statement.setObject(2, relationId);
            statement.executeUpdate();
        }
    }

    private boolean columnExists() throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 SELECT 1 FROM information_schema.columns
                 WHERE table_name='fw_node_relation' AND column_name='source_node_type_id'
                 """);
                var result = statement.executeQuery()) {
            return result.next();
        }
    }
}
