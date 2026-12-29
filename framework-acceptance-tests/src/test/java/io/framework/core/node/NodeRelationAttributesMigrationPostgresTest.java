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

class NodeRelationAttributesMigrationPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("relation_attributes_migration");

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
                    source_node_type_id UUID NOT NULL,
                    relation_type VARCHAR(120) NOT NULL
                )
                """);
        }
        try (var input =
                new org.springframework.core.io.ClassPathResource(
                                "db/migration/V16__add_node_relation_attributes.sql")
                        .getInputStream()) {
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void addsEmptyObjectForExistingRowsAndRemovesInsertDefault() throws Exception {
        UUID relationId = UUID.randomUUID();
        insertLegacyRelation(relationId);

        executeMigration();

        assertThat(readAttributes(relationId)).isEqualTo("{}");
        assertThat(columnDefault()).isNull();
        assertThatThrownBy(this::insertWithoutAttributes).isInstanceOf(SQLException.class);
    }

    @Test
    void rejectsNonObjectRelationAttributes() throws Exception {
        executeMigration();

        assertThatThrownBy(() -> insertWithAttributes(UUID.randomUUID(), "[]"))
                .isInstanceOf(SQLException.class);
        insertWithAttributes(UUID.randomUUID(), "{\"actionId\":\"document.read\"}");
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private void insertLegacyRelation(UUID id) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation(id,source_node_id,source_node_type_id,relation_type)
                 VALUES (?,?,?,'REQUESTS_ACTION')
                 """)) {
            statement.setObject(1, id);
            statement.setObject(2, UUID.randomUUID());
            statement.setObject(3, UUID.randomUUID());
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

    private String readAttributes(UUID id) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "SELECT attributes::text FROM fw_node_relation WHERE id=?")) {
            statement.setObject(1, id);
            try (var result = statement.executeQuery()) {
                result.next();
                return result.getString(1);
            }
        }
    }

    private String columnDefault() throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 SELECT column_default FROM information_schema.columns
                 WHERE table_name='fw_node_relation' AND column_name='attributes'
                 """);
                var result = statement.executeQuery()) {
            result.next();
            return result.getString(1);
        }
    }

    private void insertWithoutAttributes() throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation(id,source_node_id,source_node_type_id,relation_type)
                 VALUES (?,?,?,'REQUESTS_ACTION')
                 """)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, UUID.randomUUID());
            statement.setObject(3, UUID.randomUUID());
            statement.executeUpdate();
        }
    }

    private void insertWithAttributes(UUID id, String attributes) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation(id,source_node_id,source_node_type_id,relation_type,attributes)
                 VALUES (?,?,?,'REQUESTS_ACTION',?::jsonb)
                 """)) {
            statement.setObject(1, id);
            statement.setObject(2, UUID.randomUUID());
            statement.setObject(3, UUID.randomUUID());
            statement.setString(4, attributes);
            statement.executeUpdate();
        }
    }
}
