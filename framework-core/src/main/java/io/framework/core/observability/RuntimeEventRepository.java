package io.framework.core.observability;

import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.table;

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
        var events = table(name("fw_runtime_event"));
        var id = field(name("id"), UUID.class);
        var occurredAt = field(name("occurred_at"), OffsetDateTime.class);
        long total = dsl.fetchCount(dsl.selectFrom(events).where(condition));
        List<RuntimeEvent> rows = dsl.select(
                id,
                occurredAt,
                field(name("event_type"), String.class),
                field(name("severity"), String.class),
                field(name("correlation_id"), UUID.class),
                field(name("parent_correlation_id"), UUID.class),
                field(name("component"), String.class),
                field(name("operation"), String.class),
                field(name("outcome"), String.class),
                field(name("reason_code"), String.class),
                field(name("http_status"), Short.class),
                field(name("duration_ms"), Long.class),
                field(name("human_node_id"), UUID.class),
                field(name("app_node_id"), UUID.class),
                field(name("service_identity_node_id"), UUID.class),
                field(name("diagnostic_message"), String.class))
            .from(events)
            .where(condition)
            .orderBy(occurredAt.desc(), id.desc())
            .limit(size)
            .offset(Math.multiplyExact((long) page, size))
            .fetch(row -> new RuntimeEvent(
                row.get(id), row.get(occurredAt),
                row.get(field(name("event_type"), String.class)),
                row.get(field(name("severity"), String.class)),
                row.get(field(name("correlation_id"), UUID.class)),
                row.get(field(name("parent_correlation_id"), UUID.class)),
                row.get(field(name("component"), String.class)),
                row.get(field(name("operation"), String.class)),
                row.get(field(name("outcome"), String.class)),
                row.get(field(name("reason_code"), String.class)),
                row.get(field(name("http_status"), Short.class)),
                row.get(field(name("duration_ms"), Long.class)),
                row.get(field(name("human_node_id"), UUID.class)),
                row.get(field(name("app_node_id"), UUID.class)),
                row.get(field(name("service_identity_node_id"), UUID.class)),
                row.get(field(name("diagnostic_message"), String.class))));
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
            if (severity != null && !List.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR").contains(severity))
                throw new IllegalArgumentException("Unsupported severity filter");
            if (outcome != null && !List.of("STARTED", "SUCCEEDED", "REJECTED", "FAILED", "OBSERVED").contains(outcome))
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
                result = result.and(field(name("correlation_id"), UUID.class).eq(correlationId));
            if (eventType != null)
                result = result.and(field(name("event_type"), String.class).eq(eventType));
            if (severity != null)
                result = result.and(field(name("severity"), String.class).eq(severity));
            if (outcome != null)
                result = result.and(field(name("outcome"), String.class).eq(outcome));
            if (occurredFrom != null)
                result = result.and(field(name("occurred_at"), OffsetDateTime.class).ge(occurredFrom));
            if (occurredUntil != null)
                result = result.and(field(name("occurred_at"), OffsetDateTime.class).lt(occurredUntil));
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
