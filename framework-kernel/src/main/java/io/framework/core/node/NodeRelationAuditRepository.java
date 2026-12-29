package io.framework.core.node;

import static io.framework.core.jooq.Tables.FW_NODE_RELATION_AUDIT_EVENT;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.stereotype.Repository;

@Repository
public class NodeRelationAuditRepository {
    private final DSLContext dsl;

    public NodeRelationAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void append(Event event) {
        dsl.insertInto(FW_NODE_RELATION_AUDIT_EVENT)
                .columns(
                        FW_NODE_RELATION_AUDIT_EVENT.ID,
                        FW_NODE_RELATION_AUDIT_EVENT.RELATION_ID,
                        FW_NODE_RELATION_AUDIT_EVENT.ACTOR_KIND,
                        FW_NODE_RELATION_AUDIT_EVENT.ACTOR_NODE_ID,
                        FW_NODE_RELATION_AUDIT_EVENT.DECLARED_BY_NODE_ID,
                        FW_NODE_RELATION_AUDIT_EVENT.OPERATION,
                        FW_NODE_RELATION_AUDIT_EVENT.DECISION,
                        FW_NODE_RELATION_AUDIT_EVENT.DECISION_CONTEXT,
                        FW_NODE_RELATION_AUDIT_EVENT.OCCURRED_AT)
                .values(
                        event.id(),
                        event.relationId(),
                        event.actorKind(),
                        event.actorNodeId(),
                        event.declaredByNodeId(),
                        event.operation(),
                        event.decision(),
                        JSONB.valueOf(event.decisionContext()),
                        event.occurredAt())
                .execute();
    }

    public Optional<UUID> findFirstActorNodeId(UUID relationId, String operation) {
        var row =
                dsl.select(FW_NODE_RELATION_AUDIT_EVENT.ACTOR_NODE_ID)
                        .from(FW_NODE_RELATION_AUDIT_EVENT)
                        .where(
                                FW_NODE_RELATION_AUDIT_EVENT
                                        .RELATION_ID
                                        .eq(relationId)
                                        .and(FW_NODE_RELATION_AUDIT_EVENT.OPERATION.eq(operation))
                                        .and(
                                                FW_NODE_RELATION_AUDIT_EVENT.DECISION.eq(
                                                        NodeCodes.AUDIT_ALLOW))
                                        .and(
                                                FW_NODE_RELATION_AUDIT_EVENT.ACTOR_KIND.eq(
                                                        NodeCodes.ACTOR_HUMAN)))
                        .orderBy(
                                FW_NODE_RELATION_AUDIT_EVENT.OCCURRED_AT.asc(),
                                FW_NODE_RELATION_AUDIT_EVENT.ID.asc())
                        .limit(1)
                        .fetchOne();
        return row == null
                ? Optional.empty()
                : Optional.ofNullable(row.get(FW_NODE_RELATION_AUDIT_EVENT.ACTOR_NODE_ID));
    }

    public Optional<OffsetDateTime> findTerminalAt(UUID relationId) {
        OffsetDateTime terminalAt =
                dsl.select(FW_NODE_RELATION_AUDIT_EVENT.OCCURRED_AT)
                        .from(FW_NODE_RELATION_AUDIT_EVENT)
                        .where(
                                FW_NODE_RELATION_AUDIT_EVENT
                                        .RELATION_ID
                                        .eq(relationId)
                                        .and(
                                                FW_NODE_RELATION_AUDIT_EVENT.OPERATION.in(
                                                        NodeCodes.AUDIT_REVOKE,
                                                        NodeCodes.AUDIT_EXPIRE))
                                        .and(
                                                FW_NODE_RELATION_AUDIT_EVENT.DECISION.eq(
                                                        NodeCodes.AUDIT_ALLOW)))
                        .orderBy(
                                FW_NODE_RELATION_AUDIT_EVENT.OCCURRED_AT.desc(),
                                FW_NODE_RELATION_AUDIT_EVENT.ID.desc())
                        .limit(1)
                        .fetchOne(FW_NODE_RELATION_AUDIT_EVENT.OCCURRED_AT);
        return Optional.ofNullable(terminalAt);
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
            OffsetDateTime occurredAt) {}
}
