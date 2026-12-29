package io.framework.core.observability;

import static io.framework.core.jooq.Tables.FW_RUNTIME_EVENT;
import static org.jooq.impl.DSL.noCondition;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Read-only, paginated access to sanitized runtime event metadata. */
@Repository
public class RuntimeEventRepository {
    public static final int MAX_PAGE_SIZE = 100;

    private final DSLContext dsl;

    public RuntimeEventRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public EventPage findAll(EventFilter filter, int page, int size) {
        if (filter == null) throw new IllegalArgumentException("Runtime event filter is required");
        if (page < 0) throw new IllegalArgumentException("Page index cannot be negative");
        if (size < 1 || size > MAX_PAGE_SIZE)
            throw new IllegalArgumentException("Page size must be between 1 and " + MAX_PAGE_SIZE);

        Condition condition = filter.condition();
        long total = dsl.fetchCount(dsl.selectFrom(FW_RUNTIME_EVENT).where(condition));
        List<RuntimeEvent> rows =
                dsl.select(
                                FW_RUNTIME_EVENT.ID,
                                FW_RUNTIME_EVENT.OCCURRED_AT,
                                FW_RUNTIME_EVENT.EVENT_TYPE,
                                FW_RUNTIME_EVENT.SEVERITY,
                                FW_RUNTIME_EVENT.CORRELATION_ID,
                                FW_RUNTIME_EVENT.PARENT_CORRELATION_ID,
                                FW_RUNTIME_EVENT.COMPONENT,
                                FW_RUNTIME_EVENT.OPERATION,
                                FW_RUNTIME_EVENT.OUTCOME,
                                FW_RUNTIME_EVENT.REASON_CODE,
                                FW_RUNTIME_EVENT.HTTP_STATUS,
                                FW_RUNTIME_EVENT.DURATION_MS,
                                FW_RUNTIME_EVENT.HUMAN_NODE_ID,
                                FW_RUNTIME_EVENT.APP_NODE_ID,
                                FW_RUNTIME_EVENT.SERVICE_IDENTITY_NODE_ID,
                                FW_RUNTIME_EVENT.DIAGNOSTIC_MESSAGE)
                        .from(FW_RUNTIME_EVENT)
                        .where(condition)
                        .orderBy(FW_RUNTIME_EVENT.OCCURRED_AT.desc(), FW_RUNTIME_EVENT.ID.desc())
                        .limit(size)
                        .offset(Math.multiplyExact((long) page, size))
                        .fetch(
                                row ->
                                        new RuntimeEvent(
                                                row.get(FW_RUNTIME_EVENT.ID),
                                                row.get(FW_RUNTIME_EVENT.OCCURRED_AT),
                                                row.get(FW_RUNTIME_EVENT.EVENT_TYPE),
                                                row.get(FW_RUNTIME_EVENT.SEVERITY),
                                                row.get(FW_RUNTIME_EVENT.CORRELATION_ID),
                                                row.get(FW_RUNTIME_EVENT.PARENT_CORRELATION_ID),
                                                row.get(FW_RUNTIME_EVENT.COMPONENT),
                                                row.get(FW_RUNTIME_EVENT.OPERATION),
                                                row.get(FW_RUNTIME_EVENT.OUTCOME),
                                                row.get(FW_RUNTIME_EVENT.REASON_CODE),
                                                row.get(FW_RUNTIME_EVENT.HTTP_STATUS),
                                                row.get(FW_RUNTIME_EVENT.DURATION_MS),
                                                row.get(FW_RUNTIME_EVENT.HUMAN_NODE_ID),
                                                row.get(FW_RUNTIME_EVENT.APP_NODE_ID),
                                                row.get(FW_RUNTIME_EVENT.SERVICE_IDENTITY_NODE_ID),
                                                row.get(FW_RUNTIME_EVENT.DIAGNOSTIC_MESSAGE)));
        return new EventPage(rows, page, size, total);
    }

    public record EventFilter(
            UUID correlationId,
            String eventType,
            String severity,
            String outcome,
            OffsetDateTime occurredFrom,
            OffsetDateTime occurredUntil) {
        public EventFilter {
            if (eventType != null && (eventType.isBlank() || eventType.length() > 100))
                throw new IllegalArgumentException(
                        "Event type filter must contain 1 to 100 characters");
            if (severity != null && !RuntimeEventSeverity.isKnown(severity))
                throw new IllegalArgumentException("Unsupported severity filter");
            if (outcome != null && !RuntimeEventRecorder.Outcome.isKnown(outcome))
                throw new IllegalArgumentException("Unsupported outcome filter");
            if (occurredFrom != null
                    && occurredUntil != null
                    && !occurredFrom.isBefore(occurredUntil))
                throw new IllegalArgumentException(
                        "Event time range must have occurredFrom before occurredUntil");
        }

        public static EventFilter none() {
            return new EventFilter(null, null, null, null, null, null);
        }

        private Condition condition() {
            Condition result = noCondition();
            if (correlationId != null)
                result = result.and(FW_RUNTIME_EVENT.CORRELATION_ID.eq(correlationId));
            if (eventType != null) result = result.and(FW_RUNTIME_EVENT.EVENT_TYPE.eq(eventType));
            if (severity != null) result = result.and(FW_RUNTIME_EVENT.SEVERITY.eq(severity));
            if (outcome != null) result = result.and(FW_RUNTIME_EVENT.OUTCOME.eq(outcome));
            if (occurredFrom != null)
                result = result.and(FW_RUNTIME_EVENT.OCCURRED_AT.ge(occurredFrom));
            if (occurredUntil != null)
                result = result.and(FW_RUNTIME_EVENT.OCCURRED_AT.lt(occurredUntil));
            return result;
        }
    }

    public record RuntimeEvent(
            UUID id,
            OffsetDateTime occurredAt,
            String eventType,
            String severity,
            UUID correlationId,
            UUID parentCorrelationId,
            String component,
            String operation,
            String outcome,
            String reasonCode,
            Short httpStatus,
            Long durationMs,
            UUID humanNodeId,
            UUID appNodeId,
            UUID serviceIdentityNodeId,
            String diagnosticMessage) {}

    public record EventPage(List<RuntimeEvent> items, int page, int size, long total) {
        public EventPage {
            items = List.copyOf(items);
        }
    }
}
