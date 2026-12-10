package io.framework.core.node;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AuthRoleLegacyMigrationPostgresTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("legacy_auth")
        .withUsername("framework")
        .withPassword("framework");

    private String migrationV13;
    private String migrationV23;

    @BeforeEach
    void setUp() throws Exception {
        try (Connection connection = connection(); var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_auth_legacy_authorization_migration");
            statement.execute("DROP TABLE IF EXISTS fw_auth_role_permission");
            statement.execute("DROP TABLE IF EXISTS fw_auth_role_membership");
            statement.execute("DROP TABLE IF EXISTS fw_node_relation");
            statement.execute("CREATE TABLE fw_node_relation (id UUID PRIMARY KEY)");
        }
        migrationV13 = readMigration("db/migration/V13__human_role_authorization.sql");
        migrationV23 = readMigration("db/migration/V23__stage_legacy_auth_role_records.sql");
        execute(migrationV13);
    }

    @Test
    void stagesMembershipAndPermissionWithOriginalIdentifiersAndCompletePayloads() throws Exception {
        UUID human = UUID.randomUUID();
        UUID role = UUID.randomUUID();
        UUID grantor = UUID.randomUUID();
        UUID membership = UUID.randomUUID();
        UUID permission = UUID.randomUUID();
        OffsetDateTime validFrom = OffsetDateTime.parse("2026-12-01T00:00:00Z");
        OffsetDateTime validUntil = OffsetDateTime.parse("2027-01-01T00:00:00Z");

        try (Connection connection = connection()) {
            try (var statement = connection.prepareStatement("""
                INSERT INTO fw_auth_role_membership
                  (id,human_identity_node_id,role_node_id,status,revision,valid_from,valid_until,
                   granted_by_human_identity_node_id)
                VALUES (?,?,?,'ACTIVE',7,?,?,?)
                """)) {
                statement.setObject(1, membership);
                statement.setObject(2, human);
                statement.setObject(3, role);
                statement.setObject(4, validFrom);
                statement.setObject(5, validUntil);
                statement.setObject(6, grantor);
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }
            try (var statement = connection.prepareStatement("""
                INSERT INTO fw_auth_role_permission
                  (id,role_node_id,action,status,revision,valid_from,valid_until,
                   granted_by_human_identity_node_id)
                VALUES (?,?,?,'ACTIVE',11,?,?,?)
                """)) {
                statement.setObject(1, permission);
                statement.setObject(2, role);
                statement.setString(3, "document.read");
                statement.setObject(4, validFrom);
                statement.setObject(5, validUntil);
                statement.setObject(6, grantor);
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }
        }

        execute(migrationV23);

        try (Connection connection = connection();
             var statement = connection.prepareStatement("""
                 SELECT record_type,legacy_record,migration_status,converted_relation_id,
                        legacy_record->>'revision' AS legacy_revision,
                        legacy_record->>'granted_by_human_identity_node_id' AS legacy_grantor,
                        legacy_record->>'human_identity_node_id' AS legacy_human,
                        legacy_record->>'role_node_id' AS legacy_role,
                        legacy_record->>'action' AS legacy_action
                 FROM fw_auth_legacy_authorization_migration
                 WHERE legacy_id=?
                 """)) {
            statement.setObject(1, membership);
            try (var result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString("record_type")).isEqualTo("ROLE_MEMBERSHIP");
                assertThat(result.getString("migration_status")).isEqualTo("PENDING");
                assertThat(result.getObject("converted_relation_id")).isNull();
                assertThat(result.getString("legacy_revision")).isEqualTo("7");
                assertThat(result.getString("legacy_grantor")).isEqualTo(grantor.toString());
                assertThat(result.getString("legacy_human")).isEqualTo(human.toString());
                assertThat(result.getString("legacy_role")).isEqualTo(role.toString());
            }
            statement.setObject(1, permission);
            try (var result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString("record_type")).isEqualTo("ROLE_PERMISSION");
                assertThat(result.getString("migration_status")).isEqualTo("PENDING");
                assertThat(result.getObject("converted_relation_id")).isNull();
                assertThat(result.getString("legacy_revision")).isEqualTo("11");
                assertThat(result.getString("legacy_grantor")).isEqualTo(grantor.toString());
                assertThat(result.getString("legacy_role")).isEqualTo(role.toString());
                assertThat(result.getString("legacy_action")).isEqualTo("document.read");
            }
        }

        try (Connection connection = connection(); var statement = connection.createStatement();
             var result = statement.executeQuery("""
                 SELECT
                   (SELECT count(*) FROM fw_auth_role_membership) +
                   (SELECT count(*) FROM fw_auth_role_permission)
                 """)) {
            assertThat(result.next()).isTrue();
            assertThat(result.getInt(1)).isEqualTo(2);
        }
    }

    @Test
    void enforcesMigrationStatusAndConversionReferenceConsistency() throws Exception {
        execute(migrationV23);
        UUID id = UUID.randomUUID();
        try (Connection connection = connection();
             var statement = connection.prepareStatement("""
                 INSERT INTO fw_auth_legacy_authorization_migration
                   (record_type,legacy_id,legacy_record,migration_status,captured_at,updated_at)
                 VALUES ('ROLE_PERMISSION',?,'{}'::jsonb,'CONVERTED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                 """)) {
            statement.setObject(1, id);
            assertThatThrownBy(statement::executeUpdate).isInstanceOf(SQLException.class);
        }
    }

    private String readMigration(String resource) throws Exception {
        try (var input = new org.springframework.core.io.ClassPathResource(resource).getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void execute(String sql) throws SQLException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute(sql);
            }
            connection.commit();
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
