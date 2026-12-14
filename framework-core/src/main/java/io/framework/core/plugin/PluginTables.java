package io.framework.core.plugin;

import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.FwNode;
import io.framework.core.jooq.tables.FwNodeAttr;
import io.framework.core.jooq.tables.FwNodeType;
import io.framework.core.jooq.tables.FwPluginInstallation;
import io.framework.core.jooq.tables.FwPluginNodeBinding;
import io.framework.core.jooq.tables.FwPluginServiceGrant;
import org.jooq.Field;
import org.jooq.JSONB;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Domain aliases over jOOQ-generated tables for plugin installation persistence.
 * Schema source of truth: {@code ./scripts/jooq-codegen.sh} → {@code io.framework.core.jooq}.
 */
public final class PluginTables {
    private PluginTables() {}

    public static final FwPluginInstallation INSTALLATION = Tables.FW_PLUGIN_INSTALLATION;
    public static final FwPluginNodeBinding BINDING = Tables.FW_PLUGIN_NODE_BINDING;
    public static final FwPluginServiceGrant GRANT = Tables.FW_PLUGIN_SERVICE_GRANT;
    public static final FwNode NODE = Tables.FW_NODE;
    public static final FwNodeType NODE_TYPE = Tables.FW_NODE_TYPE;
    public static final FwNodeAttr NODE_ATTR = Tables.FW_NODE_ATTR;

    public static final Field<String> INSTALLATION_PLUGIN_ID = INSTALLATION.PLUGIN_ID;
    public static final Field<String> INSTALLATION_PLUGIN_VERSION = INSTALLATION.PLUGIN_VERSION;
    public static final Field<String> INSTALLATION_ARTIFACT_SHA256 = INSTALLATION.ARTIFACT_SHA256;
    public static final Field<String> INSTALLATION_ARTIFACT_KEY = INSTALLATION.ARTIFACT_KEY;
    public static final Field<String> INSTALLATION_STATUS = INSTALLATION.STATUS;
    public static final Field<String> INSTALLATION_FAILURE_CODE = INSTALLATION.FAILURE_CODE;
    public static final Field<Long> INSTALLATION_REVISION = INSTALLATION.REVISION;
    public static final Field<OffsetDateTime> INSTALLATION_INSTALLED_AT = INSTALLATION.INSTALLED_AT;
    public static final Field<OffsetDateTime> INSTALLATION_UPDATED_AT = INSTALLATION.UPDATED_AT;

    public static final Field<String> BINDING_PLUGIN_ID = BINDING.PLUGIN_ID;
    public static final Field<String> BINDING_CONTRIBUTION_KEY = BINDING.CONTRIBUTION_KEY;
    public static final Field<UUID> BINDING_NODE_ID = BINDING.NODE_ID;
    public static final Field<UUID> BINDING_NODE_TYPE_ID = BINDING.NODE_TYPE_ID;
    public static final Field<String> BINDING_STATUS = BINDING.STATUS;
    public static final Field<Long> BINDING_REVISION = BINDING.REVISION;
    public static final Field<OffsetDateTime> BINDING_UPDATED_AT = BINDING.UPDATED_AT;

    public static final Field<String> GRANT_PLUGIN_ID = GRANT.PLUGIN_ID;
    public static final Field<String> GRANT_SERVICE_ID = GRANT.SERVICE_ID;
    public static final Field<String> GRANT_CONTRACT_VERSION = GRANT.CONTRACT_VERSION;
    public static final Field<String> GRANT_STATUS = GRANT.STATUS;
    public static final Field<Long> GRANT_REVISION = GRANT.REVISION;
    public static final Field<OffsetDateTime> GRANT_GRANTED_AT = GRANT.GRANTED_AT;
    public static final Field<OffsetDateTime> GRANT_REVOKED_AT = GRANT.REVOKED_AT;
    public static final Field<OffsetDateTime> GRANT_UPDATED_AT = GRANT.UPDATED_AT;

    public static final Field<UUID> NODE_ID = NODE.ID;
    public static final Field<UUID> NODE_TYPE_ID = NODE.TYPE_ID;
    public static final Field<String> NODE_NAME = NODE.NAME;
    public static final Field<String> NODE_STATUS = NODE.STATUS;
    public static final Field<UUID> NODE_OWNER_NODE_ID = NODE.OWNER_NODE_ID;
    public static final Field<UUID> NODE_PARENT_NODE_ID = NODE.PARENT_NODE_ID;
    public static final Field<String> NODE_DESCRIPTION = NODE.DESCRIPTION;
    public static final Field<Long> NODE_REVISION = NODE.REVISION;
    public static final Field<OffsetDateTime> NODE_UPDATED_AT = NODE.UPDATED_AT;
    public static final Field<OffsetDateTime> NODE_ARCHIVED_AT = NODE.ARCHIVED_AT;
    public static final Field<String> NODE_ARCHIVED_FROM_STATUS = NODE.ARCHIVED_FROM_STATUS;

    public static final Field<UUID> NODE_TYPE_PK = NODE_TYPE.ID;
    public static final Field<String> NODE_TYPE_NAMESPACE = NODE_TYPE.NAMESPACE;
    public static final Field<String> NODE_TYPE_CODE = NODE_TYPE.CODE;
    public static final Field<String> NODE_TYPE_STATUS = NODE_TYPE.STATUS;
    public static final Field<JSONB> NODE_TYPE_ATTRIBUTES_SCHEMA = NODE_TYPE.ATTRIBUTES_SCHEMA;

    public static final Field<UUID> NODE_ATTR_NODE_ID = NODE_ATTR.NODE_ID;
    public static final Field<JSONB> NODE_ATTR_ATTRIBUTES = NODE_ATTR.ATTRIBUTES;
}
