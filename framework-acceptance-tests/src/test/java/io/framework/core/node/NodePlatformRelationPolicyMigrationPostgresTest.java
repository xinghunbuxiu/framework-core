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

class NodePlatformRelationPolicyMigrationPostgresTest {
    private static final UUID PLATFORM_NODE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000002");

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("platform_relation_policy");

    private String migration;
    private String migrationV22;
    private String migrationV25;
    private UUID appTypeId;
    private UUID humanTypeId;
    private UUID roleTypeId;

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
                    namespace VARCHAR(80) NOT NULL,
                    code VARCHAR(80) NOT NULL,
                    status VARCHAR(16) NOT NULL,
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
                    source_node_id UUID NOT NULL,
                    relation_type VARCHAR(120) NOT NULL,
                    declared_by_node_id UUID NOT NULL,
                    target_node_id UUID NOT NULL,
                    attributes JSONB NOT NULL
                )
                """);
        }
        appTypeId = UUID.randomUUID();
        humanTypeId = UUID.randomUUID();
        roleTypeId = UUID.randomUUID();
        insertType(appTypeId, "APP", "{\"schemaVersion\":2,\"outgoing\":[]}");
        insertType(humanTypeId, "HUMAN_IDENTITY", "{\"schemaVersion\":2,\"outgoing\":[]}");
        insertType(roleTypeId, "AUTH_ROLE", "{\"schemaVersion\":2,\"outgoing\":[]}");
        try (var input =
                new org.springframework.core.io.ClassPathResource(
                                "db/migration/V21__declare_platform_authorized_relation_types.sql")
                        .getInputStream()) {
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (var input =
                new org.springframework.core.io.ClassPathResource(
                                "db/migration/V22__separate_app_and_human_action_grants.sql")
                        .getInputStream()) {
            migrationV22 = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (var input =
                new org.springframework.core.io.ClassPathResource(
                                "db/migration/V25__make_action_scope_metadata_non_authoritative.sql")
                        .getInputStream()) {
            migrationV25 = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void isSafeBeforeFirstInstallPlatformBootstrap() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("DELETE FROM fw_node_type");
        }

        executeMigration();
        executeMigrationV22();
        executeMigrationV25();

        try (Connection connection = connection();
                var statement = connection.createStatement();
                var result = statement.executeQuery("SELECT count(*) FROM fw_node_type")) {
            result.next();
            assertThat(result.getLong(1)).isZero();
        }
    }

    @Test
    void installsAppRequestAndPlatformOnlyHumanRoleContracts() throws Exception {
        executeMigration();
        executeMigrationV22();
        executeMigrationV25();

        assertThat(readRules(appTypeId))
                .contains("\"APP.REQUESTS_ACTION\"")
                .contains("\"APP.GRANTS_ACTION\"")
                .contains("\"approvedScope\"")
                .contains("\"requestRelationId\"")
                .contains("\"SOURCE_OWNER\"")
                .contains("\"actionId\"")
                .contains("\"requestedScope\"")
                .contains("\"manifestVersion\"")
                .contains("\"SYS.APP_SERVICE_IDENTITY\"")
                .contains("\"PLATFORM_ONLY\"");
        assertThat(readRules(humanTypeId))
                .contains("\"AUTH.MEMBER_OF\"")
                .contains("\"SYS/AUTH_ROLE\"")
                .contains("\"PLATFORM_ONLY\"");
        assertThat(readRules(roleTypeId))
                .contains("\"AUTH.GRANTS_ACTION\"")
                .contains("\"PLATFORM_ONLY\"")
                .contains("\"approvedScope\"")
                .contains("\"requestRelationId\"")
                .contains("\"required\": [\"actionId\"]");
        assertThat(readRevision(appTypeId)).isEqualTo(4);
        assertThat(readRevision(humanTypeId)).isEqualTo(2);
        assertThat(readRevision(roleTypeId)).isEqualTo(4);
    }

    @Test
    void acceptsRoleGrantWithoutAppRequestLinkage() throws Exception {
        executeMigration();
        UUID roleNode = UUID.randomUUID();
        insertRelation(
                UUID.randomUUID(),
                roleTypeId,
                roleNode,
                "AUTH.GRANTS_ACTION",
                PLATFORM_NODE_ID,
                UUID.randomUUID(),
                "{\"actionId\":\"document.read\",\"approvedScope\":{}}");

        executeMigrationV22();
        executeMigrationV25();

        assertThat(readRules(roleTypeId)).contains("\"required\": [\"actionId\"]");
    }

    @Test
    void rejectsAppGrantWithoutMatchingRequestRelation() throws Exception {
        executeMigration();
        UUID appNode = UUID.randomUUID();
        insertRelation(
                UUID.randomUUID(),
                appTypeId,
                appNode,
                "APP.GRANTS_ACTION",
                PLATFORM_NODE_ID,
                UUID.randomUUID(),
                "{\"actionId\":\"document.read\",\"approvedScope\":{},\"requestRelationId\":\""
                        + UUID.randomUUID()
                        + "\"}");

        assertThatThrownBy(this::executeMigrationV22).isInstanceOf(SQLException.class);
    }

    @Test
    void rejectsExistingAppRequestNotDeclaredByItsSourceNode() throws Exception {
        UUID source = UUID.randomUUID();
        UUID unrelatedDeclarer = UUID.randomUUID();
        insertRelation(
                UUID.randomUUID(),
                appTypeId,
                source,
                "APP.REQUESTS_ACTION",
                unrelatedDeclarer,
                UUID.randomUUID(),
                "{\"actionId\":\"document.read\",\"requestedScope\":{},\"manifestVersion\":\"1.0.0\"}");

        assertThatThrownBy(this::executeMigration).isInstanceOf(SQLException.class);
        assertThat(readRules(appTypeId))
                .contains("\"schemaVersion\": 2")
                .contains("\"outgoing\": []");
    }

    @Test
    void preservesLegacyScopeMetadataButMakesItOptionalAndNonAuthoritative() throws Exception {
        executeMigration();
        UUID roleNode = UUID.randomUUID();
        insertRelation(
                UUID.randomUUID(),
                roleTypeId,
                roleNode,
                "AUTH.GRANTS_ACTION",
                PLATFORM_NODE_ID,
                UUID.randomUUID(),
                "{\"actionId\":\"document.read\",\"approvedScope\":{\"organization\":\"org-a\"}}");
        executeMigrationV22();
        executeMigrationV25();

        assertThat(readRules(roleTypeId))
                .contains(
                        "\"description\": \"Legacy metadata only; Auth does not evaluate this field.\"")
                .contains("\"required\": [\"actionId\"]");
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "SELECT attributes::text FROM fw_node_relation WHERE source_node_id=?")) {
            statement.setObject(1, roleNode);
            try (var result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).contains("\"organization\": \"org-a\"");
            }
        }
    }

    @Test
    void rejectsMalformedLegacyScopeMetadata() throws Exception {
        executeMigration();
        executeMigrationV22();
        UUID roleNode = UUID.randomUUID();
        insertRelation(
                UUID.randomUUID(),
                roleTypeId,
                roleNode,
                "AUTH.GRANTS_ACTION",
                PLATFORM_NODE_ID,
                UUID.randomUUID(),
                "{\"actionId\":\"document.read\",\"approvedScope\":\"global\"}");
        assertThatThrownBy(this::executeMigrationV25).isInstanceOf(SQLException.class);
    }

    private void insertType(UUID id, String code, String rules) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_type(id,namespace,code,status,relation_rules)
                 VALUES (?,'SYS',?,'ACTIVE',?::jsonb)
                 """)) {
            statement.setObject(1, id);
            statement.setString(2, code);
            statement.setString(3, rules);
            statement.executeUpdate();
        }
    }

    private void insertRelation(
            UUID id,
            UUID sourceType,
            UUID source,
            String relationType,
            UUID declarer,
            UUID target,
            String attributes)
            throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation(id,source_node_type_id,source_node_id,relation_type,declared_by_node_id,target_node_id,attributes)
                 VALUES (?,?,?,?,?,?,?::jsonb)
                 """)) {
            statement.setObject(1, id);
            statement.setObject(2, sourceType);
            statement.setObject(3, source);
            statement.setString(4, relationType);
            statement.setObject(5, declarer);
            statement.setObject(6, target);
            statement.setString(7, attributes);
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

    private void executeMigrationV25() throws SQLException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute(migrationV25);
            }
            connection.commit();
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

    private void executeMigrationV22() throws SQLException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute(migrationV22);
            }
            connection.commit();
        }
    }
}
