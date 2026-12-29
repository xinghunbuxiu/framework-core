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

class NodeRelationRulesMigrationPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("relation_rules_migration");

    private String migration;

    @BeforeEach
    void setUp() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_node_type");
            statement.execute(
                    """
                CREATE TABLE fw_node_type (
                    id UUID PRIMARY KEY,
                    relation_rules JSONB NOT NULL,
                    revision BIGINT NOT NULL,
                    updated_at TIMESTAMPTZ NOT NULL
                )
                """);
        }
        try (var input =
                new org.springframework.core.io.ClassPathResource(
                                "db/migration/V14__version_node_relation_rules.sql")
                        .getInputStream()) {
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void migratesValidLegacyRulesAndPreservesExplicitValues() throws Exception {
        UUID id = UUID.randomUUID();
        insert(
                id,
                """
            {"outgoing":[{"type":"APP.REQUESTS","targetTypes":["SYS/RESOURCE"],
             "cardinality":"MANY_TO_MANY","uniqueness":"PER_SOURCE",
             "allowSelf":false,"acyclic":true}]}
            """);

        executeMigration();

        String migrated = readRules(id);
        assertThat(migrated)
                .contains("\"schemaVersion\": 1")
                .contains("\"type\": \"APP.REQUESTS\"")
                .contains("\"uniqueness\": \"PER_SOURCE\"")
                .contains("\"acyclic\": true");
        assertThat(readRevision(id)).isEqualTo(2L);
    }

    @Test
    void fillsOnlyDocumentedDefaultsForLegacyRules() throws Exception {
        UUID id = UUID.randomUUID();
        insert(
                id,
                """
            {"outgoing":[{"type":"APP.REQUESTS"}]}
            """);

        executeMigration();

        String migrated = readRules(id);
        assertThat(migrated)
                .contains("\"targetTypes\": []")
                .contains("\"cardinality\": \"MANY_TO_MANY\"")
                .contains("\"uniqueness\": \"GLOBAL\"")
                .contains("\"allowSelf\": false")
                .contains("\"acyclic\": false");
        assertThat(readRevision(id)).isEqualTo(2L);
    }

    @Test
    void rejectsDuplicateOutgoingRelationTypes() throws Exception {
        UUID id = UUID.randomUUID();
        insert(
                id,
                """
            {"outgoing":[{"type":"APP.REQUESTS"},{"type":"APP.REQUESTS"}]}
            """);

        assertThatThrownBy(this::executeMigration).isInstanceOf(SQLException.class);
        assertThat(readRevision(id)).isEqualTo(1L);
    }

    @Test
    void rejectsInvalidLegacyEnumValues() throws Exception {
        UUID id = UUID.randomUUID();
        insert(
                id,
                """
            {"outgoing":[{"type":"APP.REQUESTS","cardinality":"SOME_TO_MANY"}]}
            """);

        assertThatThrownBy(this::executeMigration).isInstanceOf(SQLException.class);
        assertThat(readRevision(id)).isEqualTo(1L);
    }

    @Test
    void rejectsMalformedLegacyTargetTypesWithoutRewritingData() throws Exception {
        UUID id = UUID.randomUUID();
        String original =
                """
            {"outgoing":[{"type":"APP.REQUESTS","targetTypes":"SYS/RESOURCE"}]}
            """;
        insert(id, original);

        assertThatThrownBy(this::executeMigration).isInstanceOf(SQLException.class);
        assertThat(new com.fasterxml.jackson.databind.ObjectMapper().readTree(readRules(id)))
                .isEqualTo(new com.fasterxml.jackson.databind.ObjectMapper().readTree(original));
        assertThat(readRevision(id)).isEqualTo(1L);
    }

    @Test
    void rejectsMalformedAlreadyVersionedRulesInsteadOfSkippingThem() throws Exception {
        UUID id = UUID.randomUUID();
        insert(
                id,
                """
            {"schemaVersion":1,"outgoing":[{"type":"APP.REQUESTS","targetTypes":[],
             "cardinality":"INVALID","uniqueness":"GLOBAL","allowSelf":false,"acyclic":false}]}
            """);

        assertThatThrownBy(this::executeMigration).isInstanceOf(SQLException.class);
        assertThat(readRevision(id)).isEqualTo(1L);
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private void insert(UUID id, String rules) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "INSERT INTO fw_node_type(id, relation_rules, revision, updated_at) VALUES (?, ?::jsonb, 1, CURRENT_TIMESTAMP)")) {
            statement.setObject(1, id);
            statement.setString(2, rules);
            statement.executeUpdate();
        }
    }

    private void executeMigration() throws SQLException {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute(migration);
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

    private String compactJson(String json) throws Exception {
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(json).toString();
    }
}
