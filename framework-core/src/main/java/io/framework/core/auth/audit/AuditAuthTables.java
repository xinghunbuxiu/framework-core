package io.framework.core.auth.audit;

import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/** Typed jOOQ table/field handles for authorization decision audit persistence. */
public final class AuditAuthTables {
    private AuditAuthTables() {}

    public static final Table<Record> DECISION_EVENT = table(name("fw_authz_decision_event"));

    public static final Field<UUID> ID = field(name("id"), UUID.class);
    public static final Field<UUID> TARGET_NODE_ID = field(name("target_node_id"), UUID.class);
    public static final Field<String> ACTION_ID = field(name("action_id"), String.class);
    public static final Field<UUID> SERVICE_IDENTITY_NODE_ID =
        field(name("service_identity_node_id"), UUID.class);
    public static final Field<UUID> APP_NODE_ID = field(name("app_node_id"), UUID.class);
    public static final Field<UUID> HUMAN_NODE_ID = field(name("human_node_id"), UUID.class);
    public static final Field<String> CLIENT_ID = field(name("client_id"), String.class);
    public static final Field<String> DECISION = field(name("decision"), String.class);
    public static final Field<String> REASON_CODE = field(name("reason_code"), String.class);
    public static final Field<OffsetDateTime> EVALUATED_AT =
        field(name("evaluated_at"), OffsetDateTime.class);
    public static final Field<UUID> CORRELATION_ID = field(name("correlation_id"), UUID.class);

    /** AuthenticatedContext.attributes key for the validated App Node identity. */
    public static final String ATTR_APP_NODE_ID = "appNodeId";
}
