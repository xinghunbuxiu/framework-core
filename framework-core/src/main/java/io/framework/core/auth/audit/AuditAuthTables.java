package io.framework.core.auth.audit;

import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.FwAuthzDecisionEvent;
import org.jooq.Field;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Domain aliases over jOOQ-generated tables for authorization decision audit persistence.
 * Schema source of truth: {@code ./scripts/jooq-codegen.sh} → {@code io.framework.core.jooq}.
 */
public final class AuditAuthTables {
    private AuditAuthTables() {}

    public static final FwAuthzDecisionEvent DECISION_EVENT = Tables.FW_AUTHZ_DECISION_EVENT;

    public static final Field<UUID> ID = DECISION_EVENT.ID;
    public static final Field<UUID> TARGET_NODE_ID = DECISION_EVENT.TARGET_NODE_ID;
    public static final Field<String> ACTION_ID = DECISION_EVENT.ACTION_ID;
    public static final Field<UUID> SERVICE_IDENTITY_NODE_ID = DECISION_EVENT.SERVICE_IDENTITY_NODE_ID;
    public static final Field<UUID> APP_NODE_ID = DECISION_EVENT.APP_NODE_ID;
    public static final Field<UUID> HUMAN_NODE_ID = DECISION_EVENT.HUMAN_NODE_ID;
    public static final Field<String> CLIENT_ID = DECISION_EVENT.CLIENT_ID;
    public static final Field<String> DECISION = DECISION_EVENT.DECISION;
    public static final Field<String> REASON_CODE = DECISION_EVENT.REASON_CODE;
    public static final Field<OffsetDateTime> EVALUATED_AT = DECISION_EVENT.EVALUATED_AT;
    public static final Field<UUID> CORRELATION_ID = DECISION_EVENT.CORRELATION_ID;

    /** AuthenticatedContext.attributes key for the validated App Node identity. */
    public static final String ATTR_APP_NODE_ID = "appNodeId";
}
