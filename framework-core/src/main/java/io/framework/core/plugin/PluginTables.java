package io.framework.core.plugin;

import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/** Typed jOOQ table/field handles for plugin installation persistence. */
public final class PluginTables {
    private PluginTables() {}

    public static final Table<Record> INSTALLATION = table(name("fw_plugin_installation"));
    public static final Table<Record> BINDING = table(name("fw_plugin_node_binding"));
    public static final Table<Record> GRANT = table(name("fw_plugin_service_grant"));
    public static final Table<Record> NODE = table(name("fw_node"));
    public static final Table<Record> NODE_TYPE = table(name("fw_node_type"));
    public static final Table<Record> NODE_ATTR = table(name("fw_node_attr"));

    public static final Field<String> INSTALLATION_PLUGIN_ID = field(name("plugin_id"), String.class);
    public static final Field<String> INSTALLATION_PLUGIN_VERSION =
        field(name("plugin_version"), String.class);
    public static final Field<String> INSTALLATION_ARTIFACT_SHA256 =
        field(name("artifact_sha256"), String.class);
    public static final Field<String> INSTALLATION_ARTIFACT_KEY =
        field(name("artifact_key"), String.class);
    public static final Field<String> INSTALLATION_STATUS = field(name("status"), String.class);
    public static final Field<String> INSTALLATION_FAILURE_CODE =
        field(name("failure_code"), String.class);
    public static final Field<Long> INSTALLATION_REVISION = field(name("revision"), Long.class);
    public static final Field<OffsetDateTime> INSTALLATION_INSTALLED_AT =
        field(name("installed_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> INSTALLATION_UPDATED_AT =
        field(name("updated_at"), OffsetDateTime.class);

    public static final Field<String> BINDING_PLUGIN_ID = field(name("plugin_id"), String.class);
    public static final Field<String> BINDING_CONTRIBUTION_KEY =
        field(name("contribution_key"), String.class);
    public static final Field<UUID> BINDING_NODE_ID = field(name("node_id"), UUID.class);
    public static final Field<UUID> BINDING_NODE_TYPE_ID = field(name("node_type_id"), UUID.class);
    public static final Field<String> BINDING_STATUS = field(name("status"), String.class);
    public static final Field<Long> BINDING_REVISION = field(name("revision"), Long.class);
    public static final Field<OffsetDateTime> BINDING_UPDATED_AT =
        field(name("updated_at"), OffsetDateTime.class);

    public static final Field<String> GRANT_PLUGIN_ID = field(name("plugin_id"), String.class);
    public static final Field<String> GRANT_SERVICE_ID = field(name("service_id"), String.class);
    public static final Field<String> GRANT_CONTRACT_VERSION =
        field(name("contract_version"), String.class);
    public static final Field<String> GRANT_STATUS = field(name("status"), String.class);
    public static final Field<Long> GRANT_REVISION = field(name("revision"), Long.class);
    public static final Field<OffsetDateTime> GRANT_GRANTED_AT =
        field(name("granted_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> GRANT_REVOKED_AT =
        field(name("revoked_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> GRANT_UPDATED_AT =
        field(name("updated_at"), OffsetDateTime.class);

    public static final Field<UUID> NODE_ID = field(name("id"), UUID.class);
    public static final Field<UUID> NODE_TYPE_ID = field(name("type_id"), UUID.class);
    public static final Field<String> NODE_NAME = field(name("name"), String.class);
    public static final Field<String> NODE_STATUS = field(name("status"), String.class);
    public static final Field<UUID> NODE_OWNER_NODE_ID = field(name("owner_node_id"), UUID.class);
    public static final Field<UUID> NODE_PARENT_NODE_ID = field(name("parent_node_id"), UUID.class);
    public static final Field<String> NODE_DESCRIPTION = field(name("description"), String.class);
    public static final Field<Long> NODE_REVISION = field(name("revision"), Long.class);
    public static final Field<OffsetDateTime> NODE_UPDATED_AT =
        field(name("updated_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> NODE_ARCHIVED_AT =
        field(name("archived_at"), OffsetDateTime.class);
    public static final Field<String> NODE_ARCHIVED_FROM_STATUS =
        field(name("archived_from_status"), String.class);

    public static final Field<UUID> NODE_TYPE_PK = field(name("id"), UUID.class);
    public static final Field<String> NODE_TYPE_NAMESPACE = field(name("namespace"), String.class);
    public static final Field<String> NODE_TYPE_CODE = field(name("code"), String.class);
    public static final Field<String> NODE_TYPE_STATUS = field(name("status"), String.class);
    public static final Field<JSONB> NODE_TYPE_ATTRIBUTES_SCHEMA =
        field(name("attributes_schema"), JSONB.class);

    public static final Field<UUID> NODE_ATTR_NODE_ID = field(name("node_id"), UUID.class);
    public static final Field<JSONB> NODE_ATTR_ATTRIBUTES = field(name("attributes"), JSONB.class);
}
