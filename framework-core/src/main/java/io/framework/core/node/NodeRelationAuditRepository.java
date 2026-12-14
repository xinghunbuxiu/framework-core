package io.framework.core.node;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static io.framework.core.node.NodeTables.AUDIT_ACTOR_KIND;
import static io.framework.core.node.NodeTables.AUDIT_ACTOR_NODE_ID;
import static io.framework.core.node.NodeTables.AUDIT_DECISION;
import static io.framework.core.node.NodeTables.AUDIT_DECISION_CONTEXT;
import static io.framework.core.node.NodeTables.AUDIT_DECLARED_BY_NODE_ID;
import static io.framework.core.node.NodeTables.AUDIT_ID;
import static io.framework.core.node.NodeTables.AUDIT_OCCURRED_AT;
import static io.framework.core.node.NodeTables.AUDIT_OPERATION;
import static io.framework.core.node.NodeTables.AUDIT_RELATION_ID;
import static io.framework.core.node.NodeTables.LEGACY_CONVERTED_RELATION_ID;
import static io.framework.core.node.NodeTables.LEGACY_MIGRATION;
import static io.framework.core.node.NodeTables.LEGACY_RECORD;
import static io.framework.core.node.NodeTables.LEGACY_RECORD_TYPE;
import static io.framework.core.node.NodeTables.RELATION_AUDIT;
import static org.jooq.impl.DSL.field;

@Repository
public class NodeRelationAuditRepository {
    private final DSLContext dsl;

    public NodeRelationAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void append(Event event) {
        dsl.insertInto(RELATION_AUDIT)
            .columns(AUDIT_ID, AUDIT_RELATION_ID, AUDIT_ACTOR_KIND, AUDIT_ACTOR_NODE_ID,
                AUDIT_DECLARED_BY_NODE_ID, AUDIT_OPERATION, AUDIT_DECISION,
                AUDIT_DECISION_CONTEXT, AUDIT_OCCURRED_AT)
            .values(event.id(), event.relationId(), event.actorKind(), event.actorNodeId(),
                event.declaredByNodeId(), event.operation(), event.decision(),
                JSONB.valueOf(event.decisionContext()), event.occurredAt())
            .execute();
    }

    public Optional<UUID> findFirstActorNodeId(UUID relationId, String operation) {
        var row = dsl.select(AUDIT_ACTOR_NODE_ID)
            .from(RELATION_AUDIT)
            .where(AUDIT_RELATION_ID.eq(relationId)
                .and(AUDIT_OPERATION.eq(operation))
                .and(AUDIT_DECISION.eq(NodeCodes.AUDIT_ALLOW))
                .and(AUDIT_ACTOR_KIND.eq(NodeCodes.ACTOR_HUMAN)))
            .orderBy(AUDIT_OCCURRED_AT.asc(), AUDIT_ID.asc())
            .limit(1)
            .fetchOne();
        return row == null ? Optional.empty()
            : Optional.ofNullable(row.get(AUDIT_ACTOR_NODE_ID));
    }

    public Optional<OffsetDateTime> findTerminalAt(UUID relationId) {
        Field<OffsetDateTime> legacyRevokedAt = field(
            "NULLIF({0}->>'revoked_at','')::timestamptz", OffsetDateTime.class, LEGACY_RECORD);
        OffsetDateTime fromLegacy = dsl.select(legacyRevokedAt)
            .from(LEGACY_MIGRATION)
            .where(LEGACY_RECORD_TYPE.in(
                    NodeCodes.LEGACY_ROLE_MEMBERSHIP, NodeCodes.LEGACY_ROLE_PERMISSION)
                .and(LEGACY_CONVERTED_RELATION_ID.eq(relationId)))
            .fetchOne(legacyRevokedAt);
        if (fromLegacy != null) return Optional.of(fromLegacy);
        OffsetDateTime fromAudit = dsl.select(AUDIT_OCCURRED_AT)
            .from(RELATION_AUDIT)
            .where(AUDIT_RELATION_ID.eq(relationId)
                .and(AUDIT_OPERATION.in(NodeCodes.AUDIT_REVOKE, NodeCodes.AUDIT_EXPIRE))
                .and(AUDIT_DECISION.eq(NodeCodes.AUDIT_ALLOW)))
            .orderBy(AUDIT_OCCURRED_AT.desc(), AUDIT_ID.desc())
            .limit(1)
            .fetchOne(AUDIT_OCCURRED_AT);
        return Optional.ofNullable(fromAudit);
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
