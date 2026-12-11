package io.framework.core.node;

import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
public class NodeRelationAuditRepository {
    private final DSLContext dsl;

    public NodeRelationAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void append(Event event) {
        dsl.execute("""
            INSERT INTO fw_node_relation_audit_event
                (id,relation_id,actor_kind,actor_node_id,declared_by_node_id,
                 operation,decision,decision_context,occurred_at)
            VALUES (?,?,?,?,?,?,?,?::jsonb,?::timestamptz)
            """,
            event.id(), event.relationId(), event.actorKind(), event.actorNodeId(),
            event.declaredByNodeId(), event.operation(), event.decision(),
            event.decisionContext(), event.occurredAt());
    }

    public java.util.Optional<UUID> findFirstActorNodeId(UUID relationId, String operation) {
        var row = dsl.fetchOne("""
            SELECT actor_node_id
            FROM fw_node_relation_audit_event
            WHERE relation_id=? AND operation=? AND decision='ALLOW' AND actor_kind='HUMAN'
            ORDER BY occurred_at ASC,id ASC
            LIMIT 1
            """, relationId, operation);
        return row == null ? java.util.Optional.empty()
            : java.util.Optional.ofNullable(row.get("actor_node_id", UUID.class));
    }

    public java.util.Optional<OffsetDateTime> findTerminalAt(UUID relationId) {
        var row = dsl.fetchOne("""
            SELECT COALESCE(
                (
                    SELECT NULLIF(staged.legacy_record->>'revoked_at','')::timestamptz
                    FROM fw_auth_legacy_authorization_migration staged
                    WHERE staged.record_type IN ('ROLE_MEMBERSHIP','ROLE_PERMISSION')
                      AND staged.converted_relation_id=?
                ),
                (
                    SELECT event.occurred_at
                    FROM fw_node_relation_audit_event event
                    WHERE event.relation_id=? AND event.operation IN ('REVOKE','EXPIRE')
                      AND event.decision='ALLOW'
                    ORDER BY event.occurred_at DESC,event.id DESC
                    LIMIT 1
                )
            ) AS terminal_at
            """, relationId, relationId);
        return row == null ? java.util.Optional.empty()
            : java.util.Optional.ofNullable(row.get("terminal_at", OffsetDateTime.class));
    }

    public record Event(
        UUID id,
        UUID relationId,
        String actorKind,
        UUID actorNodeId,
        UUID declaredByNodeId,
        String operation,
        String decision,
        String decisionContext,
        OffsetDateTime occurredAt
    ) {}
}
