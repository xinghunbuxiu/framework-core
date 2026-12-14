package io.framework.core.observability;

import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static io.framework.core.observability.ObservabilityTables.APP_NODE_ID;
import static io.framework.core.observability.ObservabilityTables.COMPONENT;
import static io.framework.core.observability.ObservabilityTables.CORRELATION_ID;
import static io.framework.core.observability.ObservabilityTables.DIAGNOSTIC_MESSAGE;
import static io.framework.core.observability.ObservabilityTables.DURATION_MS;
import static io.framework.core.observability.ObservabilityTables.EVENT;
import static io.framework.core.observability.ObservabilityTables.EVENT_TYPE;
import static io.framework.core.observability.ObservabilityTables.HTTP_STATUS;
import static io.framework.core.observability.ObservabilityTables.HUMAN_NODE_ID;
import static io.framework.core.observability.ObservabilityTables.ID;
import static io.framework.core.observability.ObservabilityTables.OCCURRED_AT;
import static io.framework.core.observability.ObservabilityTables.OPERATION;
import static io.framework.core.observability.ObservabilityTables.OUTCOME;
import static io.framework.core.observability.ObservabilityTables.PARENT_CORRELATION_ID;
import static io.framework.core.observability.ObservabilityTables.REASON_CODE;
import static io.framework.core.observability.ObservabilityTables.SERVICE_IDENTITY_NODE_ID;
import static io.framework.core.observability.ObservabilityTables.SEVERITY;
import static org.jooq.impl.DSL.noCondition;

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
        long total = dsl.fetchCount(dsl.selectFrom(EVENT).where(condition));
        List<RuntimeEvent> rows = dsl.select(
                ID, OCCURRED_AT, EVENT_TYPE, SEVERITY, CORRELATION_ID, PARENT_CORRELATION_ID,
                COMPONENT, OPERATION, OUTCOME, REASON_CODE, HTTP_STATUS, DURATION_MS,
                HUMAN_NODE_ID, APP_NODE_ID, SERVICE_IDENTITY_NODE_ID, DIAGNOSTIC_MESSAGE)
            .from(EVENT)
            .where(condition)
            .orderBy(OCCURRED_AT.desc(), ID.desc())
            .limit(size)
            .offset(Math.multiplyExact((long) page, size))
            .fetch(row -> new RuntimeEvent(
                row.get(ID), row.get(OCCURRED_AT),
                row.get(EVENT_TYPE), row.get(SEVERITY),
                row.get(CORRELATION_ID), row.get(PARENT_CORRELATION_ID),
                row.get(COMPONENT), row.get(OPERATION), row.get(OUTCOME),
                row.get(REASON_CODE), row.get(HTTP_STATUS), row.get(DURATION_MS),
                row.get(HUMAN_NODE_ID), row.get(APP_NODE_ID),
                row.get(SERVICE_IDENTITY_NODE_ID), row.get(DIAGNOSTIC_MESSAGE)));
        return new EventPage(rows, page, size, total);
    }

    public record EventFilter(
        UUID correlationId,
        String eventType,
        String severity,
        String outcome,
        OffsetDateTime occurredFrom,
        OffsetDateTime occurredUntil
    ) {
        public EventFilter {
            if (eventType != null && (eventType.isBlank() || eventType.length() > 100))
                throw new IllegalArgumentException("Event type filter must contain 1 to 100 characters");
            if (severity != null && !RuntimeEventSeverity.isKnown(severity))
                throw new IllegalArgumentException("Unsupported severity filter");
            if (outcome != null && !RuntimeEventRecorder.Outcome.isKnown(outcome))
                throw new IllegalArgumentException("Unsupported outcome filter");
            if (occurredFrom != null && occurredUntil != null && !occurredFrom.isBefore(occurredUntil))
                throw new IllegalArgumentException("Event time range must have occurredFrom before occurredUntil");
        }

        public static EventFilter none() {
            return new EventFilter(null, null, null, null, null, null);
        }

        private Condition condition() {
            Condition result = noCondition();
            if (correlationId != null)
                result = result.and(CORRELATION_ID.eq(correlationId));
            if (eventType != null)
                result = result.and(EVENT_TYPE.eq(eventType));
            if (severity != null)
                result = result.and(SEVERITY.eq(severity));
            if (outcome != null)
                result = result.and(OUTCOME.eq(outcome));
            if (occurredFrom != null)
                result = result.and(OCCURRED_AT.ge(occurredFrom));
            if (occurredUntil != null)
                result = result.and(OCCURRED_AT.lt(occurredUntil));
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
        String diagnosticMessage
    ) {}

    public record EventPage(List<RuntimeEvent> items, int page, int size, long total) {
        public EventPage {
            items = List.copyOf(items);
        }
    }
}
