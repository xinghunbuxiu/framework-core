package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.testing.PostgresTestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class AuthRoleLegacyMigrationPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("legacy_auth");

    private String migrationV13;
    private String migrationV23;
    private String migrationV24;

    @BeforeEach
    void setUp() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_node_relation_audit_event");
            statement.execute("DROP TABLE IF EXISTS fw_auth_legacy_authorization_migration");
            statement.execute("DROP TABLE IF EXISTS fw_auth_role_permission");
            statement.execute("DROP TABLE IF EXISTS fw_auth_role_membership");
            statement.execute("DROP TABLE IF EXISTS fw_node_relation");
            statement.execute("DROP TABLE IF EXISTS fw_node");
            statement.execute("DROP TABLE IF EXISTS fw_node_type");
            statement.execute(
                    """
                CREATE TABLE fw_node_type (
                    id UUID PRIMARY KEY, namespace VARCHAR(80) NOT NULL,
                    code VARCHAR(80) NOT NULL, status VARCHAR(16) NOT NULL,
                    relation_rules JSONB NOT NULL DEFAULT '{}'::jsonb
                )
                """);
            statement.execute(
                    """
                CREATE TABLE fw_node (
                    id UUID PRIMARY KEY, type_id UUID NOT NULL, status VARCHAR(16) NOT NULL
                )
                """);
            statement.execute(
                    """
                CREATE TABLE fw_node_relation (
                    id UUID PRIMARY KEY, source_node_id UUID NOT NULL,
                    source_node_type_id UUID NOT NULL, relation_type VARCHAR(120) NOT NULL,
                    target_node_id UUID NOT NULL, declared_by_node_id UUID NOT NULL,
                    status VARCHAR(24) NOT NULL, uniqueness_key JSONB NOT NULL,
                    attributes JSONB NOT NULL, allow_self BOOLEAN NOT NULL,
                    valid_from TIMESTAMPTZ NOT NULL, valid_until TIMESTAMPTZ,
                    revision BIGINT NOT NULL, created_at TIMESTAMPTZ NOT NULL,
                    updated_at TIMESTAMPTZ NOT NULL
                )
                """);
            statement.execute(
                    """
                CREATE UNIQUE INDEX uq_fw_node_relation_live_key
                ON fw_node_relation(uniqueness_key)
                WHERE status IN ('ACTIVE','SUSPENDED')
                """);
            statement.execute(
                    """
                CREATE TABLE fw_node_relation_audit_event (
                    id UUID PRIMARY KEY, relation_id UUID REFERENCES fw_node_relation(id),
                    actor_kind VARCHAR(16) NOT NULL, actor_node_id UUID NOT NULL REFERENCES fw_node(id),
                    declared_by_node_id UUID REFERENCES fw_node(id), operation VARCHAR(32) NOT NULL,
                    decision VARCHAR(8) NOT NULL, decision_context JSONB NOT NULL,
                    occurred_at TIMESTAMPTZ NOT NULL
                )
                """);
        }
        migrationV13 = readMigration("db/migration/V13__human_role_authorization.sql");
        migrationV23 = readMigration("db/migration/V23__stage_legacy_auth_role_records.sql");
        migrationV24 =
                readMigration("db/migration/V24__convert_legacy_role_memberships_to_relations.sql");
        execute(migrationV13);
    }

    @Test
    void stagesMembershipAndPermissionWithOriginalIdentifiersAndCompletePayloads()
            throws Exception {
        UUID human = UUID.randomUUID();
        UUID role = UUID.randomUUID();
        UUID grantor = UUID.randomUUID();
        UUID membership = UUID.randomUUID();
        UUID permission = UUID.randomUUID();
        OffsetDateTime validFrom = OffsetDateTime.parse("2026-12-01T00:00:00Z");
        OffsetDateTime validUntil = OffsetDateTime.parse("2027-01-01T00:00:00Z");

        try (Connection connection = connection()) {
            try (var statement =
                    connection.prepareStatement(
                            """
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
            try (var statement =
                    connection.prepareStatement(
                            """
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
                var statement =
                        connection.prepareStatement(
                                """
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

        try (Connection connection = connection();
                var statement = connection.createStatement();
                var result =
                        statement.executeQuery(
                                """
                 SELECT
                   (SELECT count(*) FROM fw_auth_role_membership) +
                   (SELECT count(*) FROM fw_auth_role_permission)
                 """)) {
            assertThat(result.next()).isTrue();
            assertThat(result.getInt(1)).isEqualTo(2);
        }
    }

    @Test
    void convertsMembershipsPreservingIdentityLifecycleAndGrantorAudit() throws Exception {
        UUID humanType = UUID.randomUUID();
        UUID roleType = UUID.randomUUID();
        UUID platform = UUID.fromString("00000000-0000-4000-8000-000000000002");
        UUID humanActive = UUID.randomUUID();
        UUID humanRevoked = UUID.randomUUID();
        UUID humanExpired = UUID.randomUUID();
        UUID roleActive = UUID.randomUUID();
        UUID roleRevoked = UUID.randomUUID();
        UUID roleExpired = UUID.randomUUID();
        UUID grantor = UUID.randomUUID();
        UUID activeMembership = UUID.randomUUID();
        UUID revokedMembership = UUID.randomUUID();
        UUID expiredMembership = UUID.randomUUID();
        UUID pendingPermission = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).withNano(0);
        OffsetDateTime past = now.minusDays(2);
        OffsetDateTime future = now.plusDays(10);

        insertPlatformNodes(
                humanType,
                roleType,
                platform,
                new UUID[] {humanActive, humanRevoked, humanExpired, grantor},
                new UUID[] {roleActive, roleRevoked, roleExpired});
        insertMembership(
                activeMembership,
                humanActive,
                roleActive,
                grantor,
                "ACTIVE",
                5,
                past,
                future,
                null);
        insertMembership(
                revokedMembership,
                humanRevoked,
                roleRevoked,
                grantor,
                "REVOKED",
                8,
                past,
                null,
                past);
        insertMembership(
                expiredMembership,
                humanExpired,
                roleExpired,
                grantor,
                "ACTIVE",
                12,
                past,
                past.plusHours(1),
                null);
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_auth_role_permission
                   (id,role_node_id,action,status,revision,valid_from,valid_until,
                    granted_by_human_identity_node_id)
                 VALUES (?,?,?,'ACTIVE',3,?,?,?)
                 """)) {
            statement.setObject(1, pendingPermission);
            statement.setObject(2, roleActive);
            statement.setString(3, "document.read");
            statement.setObject(4, past);
            statement.setObject(5, future);
            statement.setObject(6, grantor);
            statement.executeUpdate();
        }

        execute(migrationV23);
        execute(migrationV24);

        assertRelation(activeMembership, humanActive, roleActive, humanType, "ACTIVE", 5, future);
        assertRelation(revokedMembership, humanRevoked, roleRevoked, humanType, "REVOKED", 8, null);
        assertRelation(
                expiredMembership,
                humanExpired,
                roleExpired,
                humanType,
                "EXPIRED",
                12,
                past.plusHours(1));

        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 SELECT
                   (SELECT count(*) FROM fw_node_relation_audit_event
                    WHERE operation='CREATE' AND actor_kind='HUMAN'
                      AND actor_node_id=?::uuid
                      AND decision_context->>'origin'='legacy-authorization-migration'),
                   (SELECT count(*) FROM fw_auth_legacy_authorization_migration
                    WHERE record_type='ROLE_MEMBERSHIP' AND migration_status='CONVERTED'),
                   (SELECT count(*) FROM fw_auth_legacy_authorization_migration
                    WHERE record_type='ROLE_PERMISSION' AND migration_status='PENDING'),
                   (SELECT count(*) FROM fw_node_relation_audit_event
                    WHERE operation='REVOKE' AND decision='ALLOW'
                      AND decision_context->>'legacyRecordType'='ROLE_MEMBERSHIP'),
                   (SELECT count(*) FROM fw_node_relation_audit_event
                    WHERE operation='EXPIRE' AND decision='ALLOW'
                      AND decision_context->>'legacyRecordType'='ROLE_MEMBERSHIP')
                 """)) {
            statement.setObject(1, grantor);
            try (var result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1)).isEqualTo(3);
                assertThat(result.getInt(2)).isEqualTo(3);
                assertThat(result.getInt(3)).isEqualTo(1);
                assertThat(result.getInt(4)).isEqualTo(1);
                assertThat(result.getInt(5)).isEqualTo(1);
            }
        }
    }

    @Test
    void refusesMembershipConversionWhenGrantorIdentityCannotBeProven() throws Exception {
        UUID humanType = UUID.randomUUID();
        UUID roleType = UUID.randomUUID();
        UUID platform = UUID.fromString("00000000-0000-4000-8000-000000000002");
        UUID human = UUID.randomUUID();
        UUID role = UUID.randomUUID();
        UUID missingGrantor = UUID.randomUUID();
        UUID membership = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now().withNano(0);
        insertPlatformNodes(humanType, roleType, platform, new UUID[] {human}, new UUID[] {role});
        insertMembership(
                membership, human, role, missingGrantor, "ACTIVE", 1, now.minusDays(1), null, null);
        execute(migrationV23);

        assertThatThrownBy(() -> execute(migrationV24)).isInstanceOf(SQLException.class);

        try (Connection connection = connection();
                var statement = connection.createStatement();
                var result =
                        statement.executeQuery(
                                """
                 SELECT
                   (SELECT count(*) FROM fw_node_relation),
                   (SELECT count(*) FROM fw_node_relation_audit_event),
                   (SELECT migration_status FROM fw_auth_legacy_authorization_migration
                    WHERE record_type='ROLE_MEMBERSHIP')
                 """)) {
            assertThat(result.next()).isTrue();
            assertThat(result.getInt(1)).isZero();
            assertThat(result.getInt(2)).isZero();
            assertThat(result.getString(3)).isEqualTo("PENDING");
        }
    }

    private void insertPlatformNodes(
            UUID humanType, UUID roleType, UUID platform, UUID[] humans, UUID[] roles)
            throws SQLException {
        try (Connection connection = connection()) {
            try (var statement =
                    connection.prepareStatement(
                            """
                INSERT INTO fw_node_type (id,namespace,code,status)
                VALUES (?,'SYS','HUMAN_IDENTITY','ACTIVE'),(?,'SYS','AUTH_ROLE','ACTIVE'),
                       ('00000000-0000-4000-8000-000000000001','SYS','PLATFORM','ACTIVE')
                """)) {
                statement.setObject(1, humanType);
                statement.setObject(2, roleType);
                statement.executeUpdate();
            }
            try (var statement =
                    connection.prepareStatement(
                            """
                UPDATE fw_node_type
                SET relation_rules='{
                    "schemaVersion":2,
                    "outgoing":[{
                        "type":"AUTH.MEMBER_OF",
                        "targetTypes":["SYS/AUTH_ROLE"],
                        "cardinality":"MANY_TO_MANY",
                        "uniqueness":"GLOBAL",
                        "allowSelf":false,
                        "acyclic":false,
                        "declarerPolicy":"PLATFORM_ONLY"
                    }]
                }'::jsonb
                WHERE id=?
                """)) {
                statement.setObject(1, humanType);
                statement.executeUpdate();
            }
            try (var statement =
                    connection.prepareStatement(
                            """
                INSERT INTO fw_node (id,type_id,status) VALUES (?,?,'ACTIVE')
                """)) {
                statement.setObject(1, platform);
                statement.setObject(2, UUID.fromString("00000000-0000-4000-8000-000000000001"));
                statement.addBatch();
                for (UUID human : humans) {
                    statement.setObject(1, human);
                    statement.setObject(2, humanType);
                    statement.addBatch();
                }
                for (UUID role : roles) {
                    statement.setObject(1, role);
                    statement.setObject(2, roleType);
                    statement.addBatch();
                }
                statement.executeBatch();
            }
        }
    }

    private void insertMembership(
            UUID id,
            UUID human,
            UUID role,
            UUID grantor,
            String status,
            long revision,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            OffsetDateTime revokedAt)
            throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_auth_role_membership
                   (id,human_identity_node_id,role_node_id,status,revision,valid_from,valid_until,
                    granted_by_human_identity_node_id,revoked_at)
                 VALUES (?,?,?,?,?,?,?,?,?)
                 """)) {
            statement.setObject(1, id);
            statement.setObject(2, human);
            statement.setObject(3, role);
            statement.setString(4, status);
            statement.setLong(5, revision);
            statement.setObject(6, validFrom);
            statement.setObject(7, validUntil);
            statement.setObject(8, grantor);
            statement.setObject(9, revokedAt);
            statement.executeUpdate();
        }
    }

    private void assertRelation(
            UUID id,
            UUID human,
            UUID role,
            UUID humanType,
            String status,
            long revision,
            OffsetDateTime validUntil)
            throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 SELECT id,source_node_id,source_node_type_id,relation_type,target_node_id,
                        declared_by_node_id,status,revision,valid_until,attributes,uniqueness_key
                 FROM fw_node_relation WHERE id=?
                 """)) {
            statement.setObject(1, id);
            try (var result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getObject("id", UUID.class)).isEqualTo(id);
                assertThat(result.getObject("source_node_id", UUID.class)).isEqualTo(human);
                assertThat(result.getObject("source_node_type_id", UUID.class))
                        .isEqualTo(humanType);
                assertThat(result.getString("relation_type")).isEqualTo("AUTH.MEMBER_OF");
                assertThat(result.getObject("target_node_id", UUID.class)).isEqualTo(role);
                assertThat(result.getObject("declared_by_node_id", UUID.class))
                        .isEqualTo(UUID.fromString("00000000-0000-4000-8000-000000000002"));
                assertThat(result.getString("status")).isEqualTo(status);
                assertThat(result.getLong("revision")).isEqualTo(revision);
                assertThat(result.getObject("valid_until", OffsetDateTime.class))
                        .isEqualTo(validUntil);
                assertThat(result.getString("attributes")).isEqualTo("{}");
                assertThat(result.getString("uniqueness_key"))
                        .contains("\"mode\": \"GLOBAL\"", "\"relationType\": \"AUTH.MEMBER_OF\"");
            }
        }
    }

    @Test
    void refreshesMembershipRowsWrittenAfterV23BeforeConversion() throws Exception {
        UUID humanType = UUID.randomUUID();
        UUID roleType = UUID.randomUUID();
        UUID platform = UUID.fromString("00000000-0000-4000-8000-000000000002");
        UUID human = UUID.randomUUID();
        UUID role = UUID.randomUUID();
        UUID grantor = UUID.randomUUID();
        UUID membership = UUID.randomUUID();
        OffsetDateTime validFrom = OffsetDateTime.now(ZoneOffset.UTC).minusDays(1).withNano(0);
        insertPlatformNodes(
                humanType, roleType, platform, new UUID[] {human, grantor}, new UUID[] {role});
        execute(migrationV23);
        insertMembership(membership, human, role, grantor, "ACTIVE", 2, validFrom, null, null);

        execute(migrationV24);

        assertRelation(membership, human, role, humanType, "ACTIVE", 2, null);
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 SELECT migration_status FROM fw_auth_legacy_authorization_migration
                 WHERE record_type='ROLE_MEMBERSHIP' AND legacy_id=?
                 """)) {
            statement.setObject(1, membership);
            try (var result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).isEqualTo("CONVERTED");
            }
        }
    }

    @Test
    void rejectsLegacyMembershipChangedAfterItsSnapshot() throws Exception {
        UUID humanType = UUID.randomUUID();
        UUID roleType = UUID.randomUUID();
        UUID platform = UUID.fromString("00000000-0000-4000-8000-000000000002");
        UUID human = UUID.randomUUID();
        UUID role = UUID.randomUUID();
        UUID grantor = UUID.randomUUID();
        UUID membership = UUID.randomUUID();
        OffsetDateTime validFrom = OffsetDateTime.now().minusDays(1).withNano(0);
        insertPlatformNodes(
                humanType, roleType, platform, new UUID[] {human, grantor}, new UUID[] {role});
        insertMembership(membership, human, role, grantor, "ACTIVE", 2, validFrom, null, null);
        execute(migrationV23);
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 UPDATE fw_auth_role_membership
                 SET revision=revision+1,updated_at=CURRENT_TIMESTAMP
                 WHERE id=?
                 """)) {
            statement.setObject(1, membership);
            statement.executeUpdate();
        }

        assertThatThrownBy(() -> execute(migrationV24)).isInstanceOf(SQLException.class);

        try (Connection connection = connection();
                var statement = connection.createStatement();
                var result = statement.executeQuery("SELECT count(*) FROM fw_node_relation")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getInt(1)).isZero();
        }
    }

    @Test
    void freshInstallWithNoPendingMembershipsDoesNotRequirePlatformBootstrap() throws Exception {
        execute(migrationV23);

        execute(migrationV24);

        try (Connection connection = connection();
                var statement = connection.createStatement();
                var result = statement.executeQuery("SELECT count(*) FROM fw_node_relation")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getInt(1)).isZero();
        }
    }

    @Test
    void enforcesMigrationStatusAndConversionReferenceConsistency() throws Exception {
        execute(migrationV23);
        UUID id = UUID.randomUUID();
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_auth_legacy_authorization_migration
                   (record_type,legacy_id,legacy_record,migration_status,captured_at,updated_at)
                 VALUES ('ROLE_PERMISSION',?,'{}'::jsonb,'CONVERTED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                 """)) {
            statement.setObject(1, id);
            assertThatThrownBy(statement::executeUpdate).isInstanceOf(SQLException.class);
        }
    }

    private String readMigration(String resource) throws Exception {
        try (var input =
                new org.springframework.core.io.ClassPathResource(resource).getInputStream()) {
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
