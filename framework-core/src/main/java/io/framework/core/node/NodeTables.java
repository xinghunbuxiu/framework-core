package io.framework.core.node;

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

/** Typed jOOQ table/field handles for Framework node persistence. */
public final class NodeTables {
    private NodeTables() {}

    public static final Table<Record> NODE = table(name("fw_node"));
    public static final Table<Record> NODE_TYPE = table(name("fw_node_type"));
    public static final Table<Record> NODE_ATTR = table(name("fw_node_attr"));
    public static final Table<Record> RELATION = table(name("fw_node_relation"));
    public static final Table<Record> RELATION_AUDIT = table(name("fw_node_relation_audit_event"));
    public static final Table<Record> PLATFORM_ROLE_CATALOG = table(name("fw_platform_role_catalog_entry"));
    public static final Table<Record> LEGACY_MIGRATION = table(name("fw_auth_legacy_authorization_migration"));

    // fw_node
    public static final Field<UUID> NODE_ID = field(name("id"), UUID.class);
    public static final Field<UUID> NODE_TYPE_ID = field(name("type_id"), UUID.class);
    public static final Field<String> NODE_NAME = field(name("name"), String.class);
    public static final Field<String> NODE_STATUS = field(name("status"), String.class);
    public static final Field<UUID> NODE_OWNER_NODE_ID = field(name("owner_node_id"), UUID.class);
    public static final Field<UUID> NODE_PARENT_NODE_ID = field(name("parent_node_id"), UUID.class);
    public static final Field<String> NODE_DESCRIPTION = field(name("description"), String.class);
    public static final Field<Long> NODE_REVISION = field(name("revision"), Long.class);
    public static final Field<OffsetDateTime> NODE_CREATED_AT = field(name("created_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> NODE_UPDATED_AT = field(name("updated_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> NODE_DELETED_AT = field(name("deleted_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> NODE_ARCHIVED_AT = field(name("archived_at"), OffsetDateTime.class);
    public static final Field<String> NODE_ARCHIVED_FROM_STATUS =
        field(name("archived_from_status"), String.class);

    // fw_node_type
    public static final Field<UUID> TYPE_ID = field(name("id"), UUID.class);
    public static final Field<String> TYPE_NAMESPACE = field(name("namespace"), String.class);
    public static final Field<String> TYPE_CODE = field(name("code"), String.class);
    public static final Field<String> TYPE_NAME = field(name("name"), String.class);
    public static final Field<UUID> TYPE_REGISTERED_BY_NODE_ID =
        field(name("registered_by_node_id"), UUID.class);
    public static final Field<String> TYPE_STATUS = field(name("status"), String.class);
    public static final Field<Integer> TYPE_SCHEMA_VERSION = field(name("schema_version"), Integer.class);
    public static final Field<JSONB> TYPE_ATTRIBUTES_SCHEMA = field(name("attributes_schema"), JSONB.class);
    public static final Field<JSONB> TYPE_RELATION_RULES = field(name("relation_rules"), JSONB.class);
    public static final Field<JSONB> TYPE_LIFECYCLE_RULES = field(name("lifecycle_rules"), JSONB.class);
    public static final Field<JSONB> TYPE_PARENT_RULES = field(name("parent_rules"), JSONB.class);
    public static final Field<String> TYPE_DESCRIPTION = field(name("description"), String.class);
    public static final Field<Long> TYPE_REVISION = field(name("revision"), Long.class);
    public static final Field<OffsetDateTime> TYPE_CREATED_AT = field(name("created_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> TYPE_UPDATED_AT = field(name("updated_at"), OffsetDateTime.class);

    // fw_node_attr
    public static final Field<UUID> ATTR_NODE_ID = field(name("node_id"), UUID.class);
    public static final Field<JSONB> ATTR_ATTRIBUTES = field(name("attributes"), JSONB.class);
    public static final Field<Long> ATTR_VERSION = field(name("version"), Long.class);
    public static final Field<OffsetDateTime> ATTR_UPDATED_AT = field(name("updated_at"), OffsetDateTime.class);

    // fw_node_relation
    public static final Field<UUID> RELATION_ID = field(name("id"), UUID.class);
    public static final Field<UUID> RELATION_SOURCE_NODE_ID = field(name("source_node_id"), UUID.class);
    public static final Field<UUID> RELATION_SOURCE_NODE_TYPE_ID =
        field(name("source_node_type_id"), UUID.class);
    public static final Field<String> RELATION_TYPE = field(name("relation_type"), String.class);
    public static final Field<UUID> RELATION_TARGET_NODE_ID = field(name("target_node_id"), UUID.class);
    public static final Field<UUID> RELATION_DECLARED_BY_NODE_ID =
        field(name("declared_by_node_id"), UUID.class);
    public static final Field<String> RELATION_STATUS = field(name("status"), String.class);
    public static final Field<JSONB> RELATION_UNIQUENESS_KEY = field(name("uniqueness_key"), JSONB.class);
    public static final Field<JSONB> RELATION_ATTRIBUTES = field(name("attributes"), JSONB.class);
    public static final Field<Boolean> RELATION_ALLOW_SELF = field(name("allow_self"), Boolean.class);
    public static final Field<OffsetDateTime> RELATION_VALID_FROM =
        field(name("valid_from"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> RELATION_VALID_UNTIL =
        field(name("valid_until"), OffsetDateTime.class);
    public static final Field<Long> RELATION_REVISION = field(name("revision"), Long.class);
    public static final Field<OffsetDateTime> RELATION_CREATED_AT =
        field(name("created_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> RELATION_UPDATED_AT =
        field(name("updated_at"), OffsetDateTime.class);

    // fw_node_relation_audit_event
    public static final Field<UUID> AUDIT_ID = field(name("id"), UUID.class);
    public static final Field<UUID> AUDIT_RELATION_ID = field(name("relation_id"), UUID.class);
    public static final Field<String> AUDIT_ACTOR_KIND = field(name("actor_kind"), String.class);
    public static final Field<UUID> AUDIT_ACTOR_NODE_ID = field(name("actor_node_id"), UUID.class);
    public static final Field<UUID> AUDIT_DECLARED_BY_NODE_ID =
        field(name("declared_by_node_id"), UUID.class);
    public static final Field<String> AUDIT_OPERATION = field(name("operation"), String.class);
    public static final Field<String> AUDIT_DECISION = field(name("decision"), String.class);
    public static final Field<JSONB> AUDIT_DECISION_CONTEXT = field(name("decision_context"), JSONB.class);
    public static final Field<OffsetDateTime> AUDIT_OCCURRED_AT =
        field(name("occurred_at"), OffsetDateTime.class);

    // fw_platform_role_catalog_entry
    public static final Field<String> CATALOG_ROLE_KEY = field(name("role_key"), String.class);
    public static final Field<UUID> CATALOG_ROLE_NODE_ID = field(name("role_node_id"), UUID.class);
    public static final Field<Integer> CATALOG_VERSION = field(name("catalog_version"), Integer.class);

    // fw_auth_legacy_authorization_migration
    public static final Field<String> LEGACY_RECORD_TYPE = field(name("record_type"), String.class);
    public static final Field<UUID> LEGACY_ID = field(name("legacy_id"), UUID.class);
    public static final Field<JSONB> LEGACY_RECORD = field(name("legacy_record"), JSONB.class);
    public static final Field<String> LEGACY_MIGRATION_STATUS = field(name("migration_status"), String.class);
    public static final Field<UUID> LEGACY_CONVERTED_RELATION_ID =
        field(name("converted_relation_id"), UUID.class);
    public static final Field<String> LEGACY_LAST_ERROR = field(name("last_error"), String.class);
    public static final Field<OffsetDateTime> LEGACY_CAPTURED_AT =
        field(name("captured_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> LEGACY_UPDATED_AT =
        field(name("updated_at"), OffsetDateTime.class);

    /** {@code jsonb->>'key'} text extraction against an attributes column. */
    public static Field<String> attrText(Field<JSONB> attributes, String key) {
        return field("{0}->>{1}", String.class, attributes, inline(key));
    }

    /** {@code uuid::text} cast used when embedding ids in JSON uniqueness keys. */
    public static Field<String> uuidText(Field<UUID> id) {
        return field("{0}::text", String.class, id);
    }
}
