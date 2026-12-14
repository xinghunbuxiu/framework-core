package io.framework.core.auth.audit;

import io.framework.api.security.AuthenticatedContext;
import org.jooq.DSLContext;

import static org.jooq.impl.DSL.*;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
public class AuthorizationDecisionAuditRepository {
    private final DSLContext dsl;

    public AuthorizationDecisionAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void append(UUID targetNodeId, String actionId, AuthenticatedContext context,
                       String decision, String reasonCode, OffsetDateTime evaluatedAt,
                       UUID correlationId) {
        UUID appNodeId = appNodeId(context);
        dsl.execute("""
            INSERT INTO fw_authz_decision_event
                (id,target_node_id,action_id,service_identity_node_id,app_node_id,
                 human_node_id,client_id,decision,reason_code,evaluated_at,correlation_id)
            VALUES (?,?,?,?,?,?,?,?,?,?::timestamptz,?)
            """,
            UUID.randomUUID(), targetNodeId, actionId,
            context == null ? null : context.serviceNodeId(),
            appNodeId,
            context == null ? null : context.humanNodeId(),
            context == null ? null : context.clientId(),
            decision, reasonCode, evaluatedAt, correlationId);
    }


    public static final int MAX_PAGE_SIZE = 100;

    public AuditPage findForHuman(UUID humanNodeId, AuditFilter filter, int page, int size) {
        if (humanNodeId == null) throw new IllegalArgumentException("HUMAN Node ID is required");
        return find(field(name("human_node_id"), UUID.class).eq(humanNodeId), filter, page, size);
    }

    public AuditPage findForApp(UUID appNodeId, AuditFilter filter, int page, int size) {
        if (appNodeId == null) throw new IllegalArgumentException("App Node ID is required");
        return find(field(name("app_node_id"), UUID.class).eq(appNodeId), filter, page, size);
    }

    public AuditPage findAllForPlatformAdministrator(AuditFilter filter, int page, int size) {
        return find(noCondition(), filter, page, size);
    }

    private AuditPage find(org.jooq.Condition readerScope, AuditFilter filter, int page, int size) {
        if (filter == null) throw new IllegalArgumentException("Audit filter is required");
        if (page < 0) throw new IllegalArgumentException("Page index cannot be negative");
        if (size < 1 || size > MAX_PAGE_SIZE)
            throw new IllegalArgumentException("Page size must be between 1 and " + MAX_PAGE_SIZE);
        long offset = Math.multiplyExact((long) page, size);

        org.jooq.Condition condition = readerScope.and(filter.condition());
        var events = table(name("fw_authz_decision_event"));
        var id = field(name("id"), UUID.class);
        var evaluatedAt = field(name("evaluated_at"), OffsetDateTime.class);
        long total = dsl.fetchCount(selectFrom(events).where(condition));
        var rows = dsl.select(
                id,
                field(name("target_node_id"), UUID.class),
                field(name("action_id"), String.class),
                field(name("service_identity_node_id"), UUID.class),
                field(name("app_node_id"), UUID.class),
                field(name("human_node_id"), UUID.class),
                field(name("client_id"), String.class),
                field(name("decision"), String.class),
                field(name("reason_code"), String.class),
                evaluatedAt,
                field(name("correlation_id"), UUID.class))
            .from(events)
            .where(condition)
            .orderBy(evaluatedAt.desc(), id.desc())
            .limit(size)
            .offset(offset)
            .fetch()
            .map(row -> new AuditEvent(
                row.get(id),
                row.get(field(name("target_node_id"), UUID.class)),
                row.get(field(name("action_id"), String.class)),
                row.get(field(name("service_identity_node_id"), UUID.class)),
                row.get(field(name("app_node_id"), UUID.class)),
                row.get(field(name("human_node_id"), UUID.class)),
                row.get(field(name("client_id"), String.class)),
                row.get(field(name("decision"), String.class)),
                row.get(field(name("reason_code"), String.class)),
                row.get(evaluatedAt),
                row.get(field(name("correlation_id"), UUID.class))));
        return new AuditPage(rows, page, size, total);
    }

    public record AuditFilter(
        UUID targetNodeId,
        String actionId,
        String decision,
        String reasonCode,
        OffsetDateTime evaluatedFrom,
        OffsetDateTime evaluatedUntil,
        UUID correlationId
    ) {
        public AuditFilter {
            if (actionId != null && actionId.isBlank())
                throw new IllegalArgumentException("Action ID filter cannot be blank");
            if (decision != null && !decision.equals("ALLOW") && !decision.equals("DENY"))
                throw new IllegalArgumentException("Decision filter must be ALLOW or DENY");
            if (reasonCode != null && reasonCode.isBlank())
                throw new IllegalArgumentException("Reason code filter cannot be blank");
            if (evaluatedFrom != null && evaluatedUntil != null
                && !evaluatedFrom.isBefore(evaluatedUntil))
                throw new IllegalArgumentException("Audit time range must have evaluatedFrom before evaluatedUntil");
        }

        public static AuditFilter none() {
            return new AuditFilter(null, null, null, null, null, null, null);
        }

        private org.jooq.Condition condition() {
            org.jooq.Condition result = noCondition();
            if (targetNodeId != null)
                result = result.and(field(name("target_node_id"), UUID.class).eq(targetNodeId));
            if (actionId != null)
                result = result.and(field(name("action_id"), String.class).eq(actionId));
            if (decision != null)
                result = result.and(field(name("decision"), String.class).eq(decision));
            if (reasonCode != null)
                result = result.and(field(name("reason_code"), String.class).eq(reasonCode));
            if (evaluatedFrom != null)
                result = result.and(field(name("evaluated_at"), OffsetDateTime.class).ge(evaluatedFrom));
            if (evaluatedUntil != null)
                result = result.and(field(name("evaluated_at"), OffsetDateTime.class).lt(evaluatedUntil));
            if (correlationId != null)
                result = result.and(field(name("correlation_id"), UUID.class).eq(correlationId));
            return result;
        }
    }

    public record AuditEvent(
        UUID id,
        UUID targetNodeId,
        String actionId,
        UUID serviceIdentityNodeId,
        UUID appNodeId,
        UUID humanNodeId,
        String clientId,
        String decision,
        String reasonCode,
        OffsetDateTime evaluatedAt,
        UUID correlationId
    ) {}

    public record AuditPage(java.util.List<AuditEvent> items, int page, int size, long total) {
        public AuditPage {
            items = java.util.List.copyOf(items);
        }
    }

    private UUID appNodeId(AuthenticatedContext context) {
        if (context == null) return null;
        Object value = context.attributes().get("appNodeId");
        if (!(value instanceof String text) || text.isBlank()) return null;
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
