package io.framework.core.auth.audit;

import io.framework.api.security.AuthenticatedContext;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.UUID;

import static io.framework.core.auth.audit.AuditAuthTables.ACTION_ID;
import static io.framework.core.auth.audit.AuditAuthTables.APP_NODE_ID;
import static io.framework.core.auth.audit.AuditAuthTables.ATTR_APP_NODE_ID;
import static io.framework.core.auth.audit.AuditAuthTables.CLIENT_ID;
import static io.framework.core.auth.audit.AuditAuthTables.CORRELATION_ID;
import static io.framework.core.auth.audit.AuditAuthTables.DECISION;
import static io.framework.core.auth.audit.AuditAuthTables.DECISION_EVENT;
import static io.framework.core.auth.audit.AuditAuthTables.EVALUATED_AT;
import static io.framework.core.auth.audit.AuditAuthTables.HUMAN_NODE_ID;
import static io.framework.core.auth.audit.AuditAuthTables.ID;
import static io.framework.core.auth.audit.AuditAuthTables.REASON_CODE;
import static io.framework.core.auth.audit.AuditAuthTables.SERVICE_IDENTITY_NODE_ID;
import static io.framework.core.auth.audit.AuditAuthTables.TARGET_NODE_ID;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectFrom;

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
        dsl.insertInto(DECISION_EVENT)
            .columns(
                ID, TARGET_NODE_ID, ACTION_ID, SERVICE_IDENTITY_NODE_ID, APP_NODE_ID,
                HUMAN_NODE_ID, CLIENT_ID, DECISION, REASON_CODE, EVALUATED_AT, CORRELATION_ID)
            .values(
                UUID.randomUUID(), targetNodeId, actionId,
                context == null ? null : context.serviceNodeId(),
                appNodeId,
                context == null ? null : context.humanNodeId(),
                context == null ? null : context.clientId(),
                decision, reasonCode, evaluatedAt, correlationId)
            .execute();
    }


    public static final int MAX_PAGE_SIZE = 100;

    public AuditPage findForHuman(UUID humanNodeId, AuditFilter filter, int page, int size) {
        if (humanNodeId == null) throw new IllegalArgumentException("HUMAN Node ID is required");
        return find(HUMAN_NODE_ID.eq(humanNodeId), filter, page, size);
    }

    public AuditPage findForApp(UUID appNodeId, AuditFilter filter, int page, int size) {
        if (appNodeId == null) throw new IllegalArgumentException("App Node ID is required");
        return find(APP_NODE_ID.eq(appNodeId), filter, page, size);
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
        long total = dsl.fetchCount(selectFrom(DECISION_EVENT).where(condition));
        var rows = dsl.select(
                ID,
                TARGET_NODE_ID,
                ACTION_ID,
                SERVICE_IDENTITY_NODE_ID,
                APP_NODE_ID,
                HUMAN_NODE_ID,
                CLIENT_ID,
                DECISION,
                REASON_CODE,
                EVALUATED_AT,
                CORRELATION_ID)
            .from(DECISION_EVENT)
            .where(condition)
            .orderBy(EVALUATED_AT.desc(), ID.desc())
            .limit(size)
            .offset(offset)
            .fetch()
            .map(row -> new AuditEvent(
                row.get(ID),
                row.get(TARGET_NODE_ID),
                row.get(ACTION_ID),
                row.get(SERVICE_IDENTITY_NODE_ID),
                row.get(APP_NODE_ID),
                row.get(HUMAN_NODE_ID),
                row.get(CLIENT_ID),
                row.get(DECISION),
                row.get(REASON_CODE),
                row.get(EVALUATED_AT),
                row.get(CORRELATION_ID)));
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
            if (decision != null
                && !AuthorizationDecision.ALLOW.matches(decision)
                && !AuthorizationDecision.DENY.matches(decision))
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
                result = result.and(TARGET_NODE_ID.eq(targetNodeId));
            if (actionId != null)
                result = result.and(ACTION_ID.eq(actionId));
            if (decision != null)
                result = result.and(DECISION.eq(decision));
            if (reasonCode != null)
                result = result.and(REASON_CODE.eq(reasonCode));
            if (evaluatedFrom != null)
                result = result.and(EVALUATED_AT.ge(evaluatedFrom));
            if (evaluatedUntil != null)
                result = result.and(EVALUATED_AT.lt(evaluatedUntil));
            if (correlationId != null)
                result = result.and(CORRELATION_ID.eq(correlationId));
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
        Object value = context.attributes().get(ATTR_APP_NODE_ID);
        if (!(value instanceof String text) || text.isBlank()) return null;
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
