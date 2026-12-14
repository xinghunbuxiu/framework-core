package io.framework.core.observability;

import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/** Typed jOOQ table/field handles for runtime event persistence. */
public final class ObservabilityTables {
    private ObservabilityTables() {}

    public static final Table<Record> EVENT = table(name("fw_runtime_event"));

    public static final Field<UUID> ID = field(name("id"), UUID.class);
    public static final Field<OffsetDateTime> OCCURRED_AT =
        field(name("occurred_at"), OffsetDateTime.class);
    public static final Field<String> EVENT_TYPE = field(name("event_type"), String.class);
    public static final Field<String> SEVERITY = field(name("severity"), String.class);
    public static final Field<UUID> CORRELATION_ID = field(name("correlation_id"), UUID.class);
    public static final Field<UUID> PARENT_CORRELATION_ID =
        field(name("parent_correlation_id"), UUID.class);
    public static final Field<String> COMPONENT = field(name("component"), String.class);
    public static final Field<String> OPERATION = field(name("operation"), String.class);
    public static final Field<String> OUTCOME = field(name("outcome"), String.class);
    public static final Field<String> REASON_CODE = field(name("reason_code"), String.class);
    public static final Field<Short> HTTP_STATUS = field(name("http_status"), Short.class);
    public static final Field<Long> DURATION_MS = field(name("duration_ms"), Long.class);
    public static final Field<UUID> HUMAN_NODE_ID = field(name("human_node_id"), UUID.class);
    public static final Field<UUID> APP_NODE_ID = field(name("app_node_id"), UUID.class);
    public static final Field<UUID> SERVICE_IDENTITY_NODE_ID =
        field(name("service_identity_node_id"), UUID.class);
    public static final Field<String> DIAGNOSTIC_MESSAGE =
        field(name("diagnostic_message"), String.class);

    public static final String COMPONENT_GATE = "GATE";
    public static final String COMPONENT_AUTH = "AUTH";
}
