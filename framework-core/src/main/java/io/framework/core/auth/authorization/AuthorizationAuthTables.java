package io.framework.core.auth.authorization;

import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/** Typed jOOQ table/field handles for Framework authorization persistence. */
public final class AuthorizationAuthTables {
    private AuthorizationAuthTables() {}

    public static final Table<Record> REVIEW = table(name("fw_app_action_request_review"));
    public static final Table<Record> NODE = table(name("fw_node"));
    public static final Table<Record> NODE_TYPE = table(name("fw_node_type"));
    public static final Table<Record> RELATION = table(name("fw_node_relation"));

    public static final Field<UUID> REVIEW_REQUEST_RELATION_ID =
        field(name("request_relation_id"), UUID.class);
    public static final Field<String> REVIEW_DECISION = field(name("decision"), String.class);
    public static final Field<UUID> REVIEW_REVIEWED_BY_HUMAN_NODE_ID =
        field(name("reviewed_by_human_node_id"), UUID.class);
    public static final Field<String> REVIEW_DECISION_REASON =
        field(name("decision_reason"), String.class);
    public static final Field<UUID> REVIEW_GRANT_RELATION_ID =
        field(name("grant_relation_id"), UUID.class);
    public static final Field<OffsetDateTime> REVIEW_REVIEWED_AT =
        field(name("reviewed_at"), OffsetDateTime.class);

    public static final Field<UUID> NODE_ID = field(name("id"), UUID.class);
    public static final Field<UUID> NODE_TYPE_ID = field(name("type_id"), UUID.class);
    public static final Field<String> NODE_STATUS = field(name("status"), String.class);
    public static final Field<Long> NODE_REVISION = field(name("revision"), Long.class);
    public static final Field<UUID> NODE_OWNER_NODE_ID = field(name("owner_node_id"), UUID.class);
    public static final Field<UUID> NODE_PARENT_NODE_ID = field(name("parent_node_id"), UUID.class);

    public static final Field<UUID> NODE_TYPE_PK = field(name("id"), UUID.class);
    public static final Field<String> NODE_TYPE_NAMESPACE = field(name("namespace"), String.class);
    public static final Field<String> NODE_TYPE_CODE = field(name("code"), String.class);
    public static final Field<String> NODE_TYPE_STATUS = field(name("status"), String.class);

    public static final Field<UUID> RELATION_ID = field(name("id"), UUID.class);
    public static final Field<UUID> RELATION_SOURCE_NODE_ID =
        field(name("source_node_id"), UUID.class);
    public static final Field<UUID> RELATION_SOURCE_NODE_TYPE_ID =
        field(name("source_node_type_id"), UUID.class);
    public static final Field<String> RELATION_TYPE = field(name("relation_type"), String.class);
    public static final Field<UUID> RELATION_TARGET_NODE_ID =
        field(name("target_node_id"), UUID.class);
    public static final Field<UUID> RELATION_DECLARED_BY_NODE_ID =
        field(name("declared_by_node_id"), UUID.class);
    public static final Field<String> RELATION_STATUS = field(name("status"), String.class);
    public static final Field<JSONB> RELATION_ATTRIBUTES = field(name("attributes"), JSONB.class);
    public static final Field<OffsetDateTime> RELATION_VALID_FROM =
        field(name("valid_from"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> RELATION_VALID_UNTIL =
        field(name("valid_until"), OffsetDateTime.class);

    /** {@code jsonb->>'key'} text extraction against an attributes column. */
    public static Field<String> attrText(Field<JSONB> attributes, String key) {
        return field("{0}->>{1}", String.class, attributes, inline(key));
    }

    /** {@code uuid::text} cast used when matching relation ids stored in JSON attributes. */
    public static Field<String> uuidText(Field<UUID> id) {
        return field("{0}::text", String.class, id);
    }
}
