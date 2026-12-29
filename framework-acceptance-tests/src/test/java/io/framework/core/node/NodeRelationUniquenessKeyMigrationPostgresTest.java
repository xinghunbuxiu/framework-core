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

class NodeRelationUniquenessKeyMigrationPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("relation_key_migration");

    private String migration;
    private String actionIdentityMigration;

    @BeforeEach
    void setUp() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_node_relation");
            statement.execute(
                    """
                CREATE TABLE fw_node_relation (
                    id UUID PRIMARY KEY,
                    source_node_type_id UUID NOT NULL,
                    relation_type VARCHAR(120) NOT NULL,
                    source_node_id UUID NOT NULL,
                    target_node_id UUID NOT NULL,
                    uniqueness_key JSONB NOT NULL,
                    attributes JSONB NOT NULL DEFAULT '{}'::jsonb,
                    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
                    revision BIGINT NOT NULL DEFAULT 1,
                    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """);
        }
        try (var input =
                new org.springframework.core.io.ClassPathResource(
                                "db/migration/V17__scope_legacy_relation_uniqueness_keys.sql")
                        .getInputStream()) {
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (var input =
                new org.springframework.core.io.ClassPathResource(
                                "db/migration/V26__include_action_id_in_relation_identity.sql")
                        .getInputStream()) {
            actionIdentityMigration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void backfillsSourceNodeTypeIntoLegacyUniquenessKeys() throws Exception {
        UUID typeId = UUID.randomUUID();
        UUID relationId = UUID.randomUUID();
        insert(
                relationId,
                typeId,
                """
            {"mode":"GLOBAL","relationType":"USES","sourceNodeId":"11111111-1111-4111-8111-111111111111",
             "targetNodeId":"22222222-2222-4222-8222-222222222222"}
            """);

        executeMigration();

        assertThat(readKey(relationId))
                .contains("\"sourceNodeTypeId\": \"" + typeId + "\"")
                .contains("\"relationType\": \"USES\"");
        assertThat(readRevision(relationId)).isEqualTo(2);

        UUID nullKeyRelationId = UUID.randomUUID();
        insert(nullKeyRelationId, typeId, "{\"sourceNodeTypeId\":null}");
        executeMigration();
        assertThat(readKey(nullKeyRelationId)).contains("\"sourceNodeTypeId\": \"" + typeId + "\"");
    }

    @Test
    void rejectsConflictingExistingSourceNodeTypeInUniquenessKey() throws Exception {
        UUID typeId = UUID.randomUUID();
        UUID conflictingTypeId = UUID.randomUUID();
        UUID relationId = UUID.randomUUID();
        insert(
                relationId,
                typeId,
                """
            {"mode":"GLOBAL","sourceNodeTypeId":"%s"}
            """
                        .formatted(conflictingTypeId));

        assertThatThrownBy(this::executeMigration).isInstanceOf(SQLException.class);
        assertThat(readKey(relationId)).contains(conflictingTypeId.toString());
    }

    @Test
    void includesActionIdInRelationIdentityAndAllowsDistinctActionsOnSameEndpoints()
            throws Exception {
        UUID typeId = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        UUID readId = UUID.randomUUID();
        UUID writeId = UUID.randomUUID();
        String baseKey =
                """
            {"mode":"GLOBAL","sourceNodeTypeId":"%s","relationType":"AUTH.GRANTS_ACTION",
             "sourceNodeId":"%s","targetNodeId":"%s"}
            """
                        .formatted(typeId, sourceId, targetId);
        insertWithAttributes(readId, typeId, baseKey, "{\"actionId\":\"document.read\"}");
        insertWithAttributes(writeId, typeId, baseKey, "{\"actionId\":\"document.write\"}");

        executeActionIdentityMigration();

        assertThat(readKey(readId)).contains("\"actionId\": \"document.read\"");
        assertThat(readKey(writeId)).contains("\"actionId\": \"document.write\"");
        assertThat(readRevision(readId)).isEqualTo(2);
        assertThat(readRevision(writeId)).isEqualTo(2);
    }

    @Test
    void rejectsActionIdentityMigrationWhenExistingLiveRelationsWouldCollide() throws Exception {
        UUID typeId = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        String key =
                """
            {"mode":"GLOBAL","sourceNodeTypeId":"%s","relationType":"AUTH.GRANTS_ACTION",
             "sourceNodeId":"%s","targetNodeId":"%s"}
            """
                        .formatted(typeId, sourceId, targetId);
        insertWithAttributes(UUID.randomUUID(), typeId, key, "{\"actionId\":\"document.read\"}");
        insertWithAttributes(UUID.randomUUID(), typeId, key, "{\"actionId\":\"document.read\"}");

        assertThatThrownBy(this::executeActionIdentityMigration).isInstanceOf(SQLException.class);
    }

    private void insertWithAttributes(
            UUID relationId, UUID sourceNodeTypeId, String key, String attributes)
            throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation(id,source_node_type_id,relation_type,source_node_id,target_node_id,uniqueness_key,attributes)
                 VALUES (?,?,?,'11111111-1111-4111-8111-111111111111','22222222-2222-4222-8222-222222222222',?::jsonb,?::jsonb)
                 """)) {
            statement.setObject(1, relationId);
            statement.setObject(2, sourceNodeTypeId);
            statement.setString(
                    3, key.contains("AUTH.GRANTS_ACTION") ? "AUTH.GRANTS_ACTION" : "USES");
            statement.setString(4, key);
            statement.setString(5, attributes);
            statement.executeUpdate();
        }
    }

    private void executeActionIdentityMigration() throws SQLException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute(actionIdentityMigration);
            }
            connection.commit();
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private void insert(UUID relationId, UUID sourceNodeTypeId, String key) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation(id,source_node_type_id,relation_type,source_node_id,target_node_id,uniqueness_key)
                 VALUES (?,?,'USES','11111111-1111-4111-8111-111111111111','22222222-2222-4222-8222-222222222222',?::jsonb)
                 """)) {
            statement.setObject(1, relationId);
            statement.setObject(2, sourceNodeTypeId);
            statement.setString(3, key);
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

    private long readRevision(UUID relationId) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "SELECT revision FROM fw_node_relation WHERE id=?")) {
            statement.setObject(1, relationId);
            try (var result = statement.executeQuery()) {
                result.next();
                return result.getLong(1);
            }
        }
    }

    private String readKey(UUID relationId) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "SELECT uniqueness_key::text FROM fw_node_relation WHERE id=?")) {
            statement.setObject(1, relationId);
            try (var result = statement.executeQuery()) {
                result.next();
                return result.getString(1);
            }
        }
    }
}
