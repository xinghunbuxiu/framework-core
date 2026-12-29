package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.testing.PostgresTestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class NodeRelationAuditMigrationPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("relation_audit");

    private String migration;

    @BeforeEach
    void setUp() throws Exception {
        try (Connection connection = connection();
                var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fw_node_relation_audit_event");
            statement.execute("DROP TABLE IF EXISTS fw_node_relation");
            statement.execute("DROP TABLE IF EXISTS fw_node");
            statement.execute("CREATE TABLE fw_node (id UUID PRIMARY KEY)");
            statement.execute("CREATE TABLE fw_node_relation (id UUID PRIMARY KEY)");
        }
        try (var input =
                new org.springframework.core.io.ClassPathResource(
                                "db/migration/V19__create_node_relation_audit_events.sql")
                        .getInputStream()) {
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        executeMigration();
    }

    @Test
    void recordsActorDeclarerOperationAndDecisionContext() throws Exception {
        UUID actor = UUID.randomUUID();
        UUID declarer = UUID.randomUUID();
        UUID relation = UUID.randomUUID();
        insertNode(actor);
        insertNode(declarer);
        insertRelation(relation);
        UUID eventId = UUID.randomUUID();

        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation_audit_event
                   (id,relation_id,actor_kind,actor_node_id,declared_by_node_id,
                    operation,decision,decision_context,occurred_at)
                 VALUES (?,?,?,?,?,'CREATE','ALLOW','{"action":"relation.create"}',?)
                 """)) {
            statement.setObject(1, eventId);
            statement.setObject(2, relation);
            statement.setString(3, "SERVICE");
            statement.setObject(4, actor);
            statement.setObject(5, declarer);
            statement.setObject(6, OffsetDateTime.parse("2026-12-10T00:00:00Z"));
            assertThat(statement.executeUpdate()).isEqualTo(1);
        }

        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 SELECT actor_kind,actor_node_id,declared_by_node_id,operation,decision,
                        decision_context->>'action'
                 FROM fw_node_relation_audit_event WHERE id=?
                 """)) {
            statement.setObject(1, eventId);
            try (var result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).isEqualTo("SERVICE");
                assertThat(result.getObject(2, UUID.class)).isEqualTo(actor);
                assertThat(result.getObject(3, UUID.class)).isEqualTo(declarer);
                assertThat(result.getString(4)).isEqualTo("CREATE");
                assertThat(result.getString(5)).isEqualTo("ALLOW");
                assertThat(result.getString(6)).isEqualTo("relation.create");
            }
        }
    }

    @Test
    void rejectsUnknownActorKindOperationDecisionAndNonObjectContext() throws Exception {
        UUID actor = UUID.randomUUID();
        insertNode(actor);
        assertThatThrownBy(() -> insertAudit("ROBOT", actor, "CREATE", "ALLOW", "{}"))
                .isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> insertAudit("HUMAN", actor, "PURGE", "ALLOW", "{}"))
                .isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> insertAudit("HUMAN", actor, "CREATE", "MAYBE", "{}"))
                .isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> insertAudit("HUMAN", actor, "CREATE", "DENY", "[]"))
                .isInstanceOf(SQLException.class);
    }

    @Test
    void enforcesActorAndRelationForeignKeys() throws Exception {
        UUID actor = UUID.randomUUID();
        insertNode(actor);
        UUID missingRelation = UUID.randomUUID();
        assertThatThrownBy(
                        () ->
                                insertAuditWithRelation(
                                        "HUMAN", actor, missingRelation, "CREATE", "ALLOW", "{}"))
                .isInstanceOf(SQLException.class);

        UUID missingActor = UUID.randomUUID();
        assertThatThrownBy(() -> insertAudit("HUMAN", missingActor, "CREATE", "ALLOW", "{}"))
                .isInstanceOf(SQLException.class);
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private void insertNode(UUID id) throws SQLException {
        try (Connection connection = connection();
                var statement = connection.prepareStatement("INSERT INTO fw_node(id) VALUES (?)")) {
            statement.setObject(1, id);
            statement.executeUpdate();
        }
    }

    private void insertRelation(UUID id) throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                "INSERT INTO fw_node_relation(id) VALUES (?)")) {
            statement.setObject(1, id);
            statement.executeUpdate();
        }
    }

    private void insertAuditWithRelation(
            String actorKind,
            UUID actor,
            UUID relation,
            String operation,
            String decision,
            String context)
            throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation_audit_event
                   (id,relation_id,actor_kind,actor_node_id,operation,decision,decision_context,occurred_at)
                 VALUES (?,?,?,?,?, ?,?::jsonb,CURRENT_TIMESTAMP)
                 """)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, relation);
            statement.setString(3, actorKind);
            statement.setObject(4, actor);
            statement.setString(5, operation);
            statement.setString(6, decision);
            statement.setString(7, context);
            statement.executeUpdate();
        }
    }

    private void insertAudit(
            String actorKind, UUID actor, String operation, String decision, String context)
            throws SQLException {
        try (Connection connection = connection();
                var statement =
                        connection.prepareStatement(
                                """
                 INSERT INTO fw_node_relation_audit_event
                   (id,actor_kind,actor_node_id,operation,decision,decision_context,occurred_at)
                 VALUES (?,?,?, ?,?,?::jsonb,CURRENT_TIMESTAMP)
                 """)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setString(2, actorKind);
            statement.setObject(3, actor);
            statement.setString(4, operation);
            statement.setString(5, decision);
            statement.setString(6, context);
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
}
