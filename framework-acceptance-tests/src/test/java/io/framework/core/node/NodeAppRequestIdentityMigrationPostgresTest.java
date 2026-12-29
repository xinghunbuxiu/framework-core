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
import org.springframework.core.io.ClassPathResource;

class NodeAppRequestIdentityMigrationPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("app_request_identity");

    private String migration;

    @BeforeEach
    void setUp() throws Exception {
        try (var input =
                new ClassPathResource(
                                "db/migration/V28__include_action_id_in_app_request_identity.sql")
                        .getInputStream()) {
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_node_relation");
            statement.execute(
                    """
                CREATE TABLE fw_node_relation (
                    id UUID PRIMARY KEY,
                    relation_type VARCHAR(120) NOT NULL,
                    uniqueness_key JSONB NOT NULL,
                    attributes JSONB NOT NULL,
                    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
                    revision BIGINT NOT NULL DEFAULT 1,
                    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """);
        }
    }

    @Test
    void backfillsActionIdAndAllowsDifferentActionsForSameAppAndTarget() throws Exception {
        UUID typeId = UUID.randomUUID();
        UUID appId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        UUID readId = insert(typeId, appId, targetId, "document.read");
        UUID writeId = insert(typeId, appId, targetId, "document.write");

        executeMigration();

        assertThat(readKey(readId)).contains("document.read");
        assertThat(readKey(writeId)).contains("document.write");
        assertThat(readRevision(readId)).isEqualTo(2);
        assertThat(readRevision(writeId)).isEqualTo(2);
    }

    @Test
    void abortsWhenLiveRequestHasNoActionId() throws Exception {
        UUID id = UUID.randomUUID();
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation(id,relation_type,uniqueness_key,attributes)
                 VALUES (?,'APP.REQUESTS_ACTION','{}'::jsonb,'{}'::jsonb)
                 """)) {
            statement.setObject(1, id);
            statement.executeUpdate();
        }

        assertThatThrownBy(this::executeMigration).isInstanceOf(SQLException.class);
    }

    @Test
    void abortsWhenActionAwareIdentityWouldCollide() throws Exception {
        UUID typeId = UUID.randomUUID();
        UUID appId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        insert(typeId, appId, targetId, "document.read");
        insert(typeId, appId, targetId, "document.read");

        assertThatThrownBy(this::executeMigration).isInstanceOf(SQLException.class);
    }

    private UUID insert(UUID typeId, UUID appId, UUID targetId, String action) throws SQLException {
        UUID id = UUID.randomUUID();
        String key =
                """
            {"mode":"GLOBAL","sourceNodeTypeId":"%s","relationType":"APP.REQUESTS_ACTION",
             "sourceNodeId":"%s","targetNodeId":"%s"}
            """
                        .formatted(typeId, appId, targetId);
        String attributes = "{\"actionId\":\"" + action + "\",\"manifestVersion\":\"1\"}";
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation(id,relation_type,uniqueness_key,attributes)
                 VALUES (?,'APP.REQUESTS_ACTION',?::jsonb,?::jsonb)
                 """)) {
            statement.setObject(1, id);
            statement.setString(2, key);
            statement.setString(3, attributes);
            statement.executeUpdate();
        }
        return id;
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

    private String readKey(UUID id) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "SELECT uniqueness_key::text FROM fw_node_relation WHERE id=?")) {
            statement.setObject(1, id);
            try (var result = statement.executeQuery()) {
                result.next();
                return result.getString(1);
            }
        }
    }

    private long readRevision(UUID id) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "SELECT revision FROM fw_node_relation WHERE id=?")) {
            statement.setObject(1, id);
            try (var result = statement.executeQuery()) {
                result.next();
                return result.getLong(1);
            }
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
