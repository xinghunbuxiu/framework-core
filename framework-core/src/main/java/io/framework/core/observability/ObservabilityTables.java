package io.framework.core.observability;

import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.FwRuntimeEvent;
import org.jooq.Field;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Domain aliases over jOOQ-generated tables for runtime event persistence.
 * Schema source of truth: {@code ./scripts/jooq-codegen.sh} → {@code io.framework.core.jooq}.
 */
public final class ObservabilityTables {
    private ObservabilityTables() {}

    public static final FwRuntimeEvent EVENT = Tables.FW_RUNTIME_EVENT;

    public static final Field<UUID> ID = EVENT.ID;
    public static final Field<OffsetDateTime> OCCURRED_AT = EVENT.OCCURRED_AT;
    public static final Field<String> EVENT_TYPE = EVENT.EVENT_TYPE;
    public static final Field<String> SEVERITY = EVENT.SEVERITY;
    public static final Field<UUID> CORRELATION_ID = EVENT.CORRELATION_ID;
    public static final Field<UUID> PARENT_CORRELATION_ID = EVENT.PARENT_CORRELATION_ID;
    public static final Field<String> COMPONENT = EVENT.COMPONENT;
    public static final Field<String> OPERATION = EVENT.OPERATION;
    public static final Field<String> OUTCOME = EVENT.OUTCOME;
    public static final Field<String> REASON_CODE = EVENT.REASON_CODE;
    public static final Field<Short> HTTP_STATUS = EVENT.HTTP_STATUS;
    public static final Field<Long> DURATION_MS = EVENT.DURATION_MS;
    public static final Field<UUID> HUMAN_NODE_ID = EVENT.HUMAN_NODE_ID;
    public static final Field<UUID> APP_NODE_ID = EVENT.APP_NODE_ID;
    public static final Field<UUID> SERVICE_IDENTITY_NODE_ID = EVENT.SERVICE_IDENTITY_NODE_ID;
    public static final Field<String> DIAGNOSTIC_MESSAGE = EVENT.DIAGNOSTIC_MESSAGE;

    public static final String COMPONENT_GATE = "GATE";
    public static final String COMPONENT_AUTH = "AUTH";
}
