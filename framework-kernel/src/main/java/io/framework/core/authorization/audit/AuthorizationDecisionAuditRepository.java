package io.framework.core.authorization.audit;

import static io.framework.core.authorization.audit.AuthorizationDecisionAuditAttributes.ATTR_APP_NODE_ID;
import static io.framework.core.jooq.Tables.FW_AUTHZ_DECISION_EVENT;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectFrom;

import io.framework.api.security.AuthenticatedContext;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

@Repository
public class AuthorizationDecisionAuditRepository {
    private final DSLContext dsl;

    public AuthorizationDecisionAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void append(
            UUID targetNodeId,
            String actionId,
            AuthenticatedContext context,
            String decision,
            String reasonCode,
            OffsetDateTime evaluatedAt,
            UUID correlationId) {
        UUID appNodeId = appNodeId(context);
        dsl.insertInto(FW_AUTHZ_DECISION_EVENT)
                .columns(
                        FW_AUTHZ_DECISION_EVENT.ID,
                        FW_AUTHZ_DECISION_EVENT.TARGET_NODE_ID,
                        FW_AUTHZ_DECISION_EVENT.ACTION_ID,
                        FW_AUTHZ_DECISION_EVENT.SERVICE_IDENTITY_NODE_ID,
                        FW_AUTHZ_DECISION_EVENT.APP_NODE_ID,
                        FW_AUTHZ_DECISION_EVENT.HUMAN_NODE_ID,
                        FW_AUTHZ_DECISION_EVENT.CLIENT_ID,
                        FW_AUTHZ_DECISION_EVENT.DECISION,
                        FW_AUTHZ_DECISION_EVENT.REASON_CODE,
                        FW_AUTHZ_DECISION_EVENT.EVALUATED_AT,
                        FW_AUTHZ_DECISION_EVENT.CORRELATION_ID)
                .values(
                        UUID.randomUUID(),
                        targetNodeId,
                        actionId,
                        context == null ? null : context.serviceNodeId(),
                        appNodeId,
                        context == null ? null : context.humanNodeId(),
                        context == null ? null : context.clientId(),
                        decision,
                        reasonCode,
                        evaluatedAt,
                        correlationId)
                .execute();
    }

    public static final int MAX_PAGE_SIZE = 100;

    public AuditPage findForHuman(UUID humanNodeId, AuditFilter filter, int page, int size) {
        if (humanNodeId == null) throw new IllegalArgumentException("HUMAN Node ID is required");
        return find(FW_AUTHZ_DECISION_EVENT.HUMAN_NODE_ID.eq(humanNodeId), filter, page, size);
    }

    public AuditPage findForApp(UUID appNodeId, AuditFilter filter, int page, int size) {
        if (appNodeId == null) throw new IllegalArgumentException("App Node ID is required");
        return find(FW_AUTHZ_DECISION_EVENT.APP_NODE_ID.eq(appNodeId), filter, page, size);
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
        long total = dsl.fetchCount(selectFrom(FW_AUTHZ_DECISION_EVENT).where(condition));
        var rows =
                dsl.select(
                                FW_AUTHZ_DECISION_EVENT.ID,
                                FW_AUTHZ_DECISION_EVENT.TARGET_NODE_ID,
                                FW_AUTHZ_DECISION_EVENT.ACTION_ID,
                                FW_AUTHZ_DECISION_EVENT.SERVICE_IDENTITY_NODE_ID,
                                FW_AUTHZ_DECISION_EVENT.APP_NODE_ID,
                                FW_AUTHZ_DECISION_EVENT.HUMAN_NODE_ID,
                                FW_AUTHZ_DECISION_EVENT.CLIENT_ID,
                                FW_AUTHZ_DECISION_EVENT.DECISION,
                                FW_AUTHZ_DECISION_EVENT.REASON_CODE,
                                FW_AUTHZ_DECISION_EVENT.EVALUATED_AT,
                                FW_AUTHZ_DECISION_EVENT.CORRELATION_ID)
                        .from(FW_AUTHZ_DECISION_EVENT)
                        .where(condition)
                        .orderBy(
                                FW_AUTHZ_DECISION_EVENT.EVALUATED_AT.desc(),
                                FW_AUTHZ_DECISION_EVENT.ID.desc())
                        .limit(size)
                        .offset(offset)
                        .fetch()
                        .map(
                                row ->
                                        new AuditEvent(
                                                row.get(FW_AUTHZ_DECISION_EVENT.ID),
                                                row.get(FW_AUTHZ_DECISION_EVENT.TARGET_NODE_ID),
                                                row.get(FW_AUTHZ_DECISION_EVENT.ACTION_ID),
                                                row.get(
                                                        FW_AUTHZ_DECISION_EVENT
                                                                .SERVICE_IDENTITY_NODE_ID),
                                                row.get(FW_AUTHZ_DECISION_EVENT.APP_NODE_ID),
                                                row.get(FW_AUTHZ_DECISION_EVENT.HUMAN_NODE_ID),
                                                row.get(FW_AUTHZ_DECISION_EVENT.CLIENT_ID),
                                                row.get(FW_AUTHZ_DECISION_EVENT.DECISION),
                                                row.get(FW_AUTHZ_DECISION_EVENT.REASON_CODE),
                                                row.get(FW_AUTHZ_DECISION_EVENT.EVALUATED_AT),
                                                row.get(FW_AUTHZ_DECISION_EVENT.CORRELATION_ID)));
        return new AuditPage(rows, page, size, total);
    }

    public record AuditFilter(
            UUID targetNodeId,
            String actionId,
            String decision,
            String reasonCode,
            OffsetDateTime evaluatedFrom,
            OffsetDateTime evaluatedUntil,
            UUID correlationId) {
        public AuditFilter {
            if (actionId != null && actionId.isBlank())
                throw new IllegalArgumentException("Action ID filter cannot be blank");
            if (decision != null
                    && !AuthorizationDecision.ALLOW.matches(decision)
                    && !AuthorizationDecision.DENY.matches(decision))
                throw new IllegalArgumentException("Decision filter must be ALLOW or DENY");
            if (reasonCode != null && reasonCode.isBlank())
                throw new IllegalArgumentException("Reason code filter cannot be blank");
            if (evaluatedFrom != null
                    && evaluatedUntil != null
                    && !evaluatedFrom.isBefore(evaluatedUntil))
                throw new IllegalArgumentException(
                        "Audit time range must have evaluatedFrom before evaluatedUntil");
        }

        public static AuditFilter none() {
            return new AuditFilter(null, null, null, null, null, null, null);
        }

        private org.jooq.Condition condition() {
            org.jooq.Condition result = noCondition();
            if (targetNodeId != null)
                result = result.and(FW_AUTHZ_DECISION_EVENT.TARGET_NODE_ID.eq(targetNodeId));
            if (actionId != null)
                result = result.and(FW_AUTHZ_DECISION_EVENT.ACTION_ID.eq(actionId));
            if (decision != null)
                result = result.and(FW_AUTHZ_DECISION_EVENT.DECISION.eq(decision));
            if (reasonCode != null)
                result = result.and(FW_AUTHZ_DECISION_EVENT.REASON_CODE.eq(reasonCode));
            if (evaluatedFrom != null)
                result = result.and(FW_AUTHZ_DECISION_EVENT.EVALUATED_AT.ge(evaluatedFrom));
            if (evaluatedUntil != null)
                result = result.and(FW_AUTHZ_DECISION_EVENT.EVALUATED_AT.lt(evaluatedUntil));
            if (correlationId != null)
                result = result.and(FW_AUTHZ_DECISION_EVENT.CORRELATION_ID.eq(correlationId));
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
            UUID correlationId) {}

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
