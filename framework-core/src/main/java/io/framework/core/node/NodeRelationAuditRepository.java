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
            VALUES (?,?,?,?,?,?,?,?::jsonb,?)
            """,
            event.id(), event.relationId(), event.actorKind(), event.actorNodeId(),
            event.declaredByNodeId(), event.operation(), event.decision(),
            event.decisionContext(), event.occurredAt());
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
