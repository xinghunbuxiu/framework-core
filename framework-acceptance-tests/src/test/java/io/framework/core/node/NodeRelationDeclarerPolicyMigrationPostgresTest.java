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

class NodeRelationDeclarerPolicyMigrationPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("relation_policy_v2");

    private String migration;

    @BeforeEach
    void setUp() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_node_relation");
            statement.execute("DROP TABLE IF EXISTS fw_node_type");
            statement.execute(
                    """
                CREATE TABLE fw_node_type (
                    id UUID PRIMARY KEY,
                    relation_rules JSONB NOT NULL,
                    revision BIGINT NOT NULL DEFAULT 1,
                    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """);
            statement.execute(
                    """
                CREATE TABLE fw_node_relation (
                    id UUID PRIMARY KEY,
                    source_node_type_id UUID NOT NULL,
                    declared_by_node_id UUID NOT NULL,
                    status VARCHAR(16) NOT NULL,
                    valid_until TIMESTAMPTZ
                )
                """);
        }
        try (var input =
                new org.springframework.core.io.ClassPathResource(
                                "db/migration/V20__declare_relation_mutation_policy.sql")
                        .getInputStream()) {
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void migratesLegacyRulesToPlatformOnlyAndPreservesExistingMetadata() throws Exception {
        UUID typeId = UUID.randomUUID();
        insert(
                typeId,
                """
            {"schemaVersion":1,"outgoing":[
              {"type":"MEMBER_OF","targetTypes":["SYS/AUTH_ROLE"],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL",
               "allowSelf":false,"acyclic":false,
               "attributesSchema":{"type":"object","additionalProperties":false}}
            ]}
            """);

        executeMigration();

        assertThat(readRules(typeId))
                .contains("\"schemaVersion\": 2")
                .contains("\"declarerPolicy\": \"PLATFORM_ONLY\"")
                .contains("\"type\": \"MEMBER_OF\"")
                .contains("\"attributesSchema\"");
        assertThat(readRevision(typeId)).isEqualTo(2);
    }

    @Test
    void rejectsLiveLegacyRelationWithNonPlatformDeclarer() throws Exception {
        UUID typeId = UUID.randomUUID();
        insert(
                typeId,
                """
            {"schemaVersion":1,"outgoing":[
              {"type":"OWNS","targetTypes":[],"cardinality":"MANY_TO_MANY",
               "uniqueness":"GLOBAL","allowSelf":false,"acyclic":false}
            ]}
            """);
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation(id,source_node_type_id,declared_by_node_id,status)
                 VALUES (?,?,?,'ACTIVE')
                 """)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, typeId);
            statement.setObject(3, UUID.randomUUID());
            statement.executeUpdate();
        }

        assertThatThrownBy(this::executeMigration)
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("live legacy relations are not platform-declared");
        assertThat(readRules(typeId)).contains("\"schemaVersion\": 1");
    }

    @Test
    void migratesEmptyContractsAndRejectsUnsupportedOrMalformedContracts() throws Exception {
        UUID emptyId = UUID.randomUUID();
        insert(emptyId, "{\"schemaVersion\":1,\"outgoing\":[]}");
        executeMigration();
        assertThat(readRules(emptyId)).contains("\"schemaVersion\": 2");

        reset();
        UUID invalidId = UUID.randomUUID();
        insert(invalidId, "{\"schemaVersion\":3,\"outgoing\":[]}");
        assertThatThrownBy(this::executeMigration).isInstanceOf(SQLException.class);
        assertThat(readRules(invalidId)).contains("\"schemaVersion\": 3");
    }

    private void reset() throws SQLException {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("TRUNCATE fw_node_type");
        }
    }

    private void insert(UUID id, String rules) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "INSERT INTO fw_node_type(id,relation_rules) VALUES (?,?::jsonb)")) {
            statement.setObject(1, id);
            statement.setString(2, rules);
            statement.executeUpdate();
        }
    }

    private String readRules(UUID id) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "SELECT relation_rules::text FROM fw_node_type WHERE id=?")) {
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
                                "SELECT revision FROM fw_node_type WHERE id=?")) {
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

    private void executeMigration() throws SQLException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute(migration);
            }
            connection.commit();
        }
    }
}
