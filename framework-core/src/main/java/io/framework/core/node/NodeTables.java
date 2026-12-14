package io.framework.core.node;

import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.FwAuthLegacyAuthorizationMigration;
import io.framework.core.jooq.tables.FwNode;
import io.framework.core.jooq.tables.FwNodeAttr;
import io.framework.core.jooq.tables.FwNodeRelation;
import io.framework.core.jooq.tables.FwNodeRelationAuditEvent;
import io.framework.core.jooq.tables.FwNodeType;
import io.framework.core.jooq.tables.FwPlatformRoleCatalogEntry;
import org.jooq.Field;
import org.jooq.JSONB;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;

/**
 * Domain aliases over jOOQ-generated tables for Framework node persistence.
 * Schema source of truth: {@code ./scripts/jooq-codegen.sh} → {@code io.framework.core.jooq}.
 */
public final class NodeTables {
    private NodeTables() {}

    public static final FwNode NODE = Tables.FW_NODE;
    public static final FwNodeType NODE_TYPE = Tables.FW_NODE_TYPE;
    public static final FwNodeAttr NODE_ATTR = Tables.FW_NODE_ATTR;
    public static final FwNodeRelation RELATION = Tables.FW_NODE_RELATION;
    public static final FwNodeRelationAuditEvent RELATION_AUDIT = Tables.FW_NODE_RELATION_AUDIT_EVENT;
    public static final FwPlatformRoleCatalogEntry PLATFORM_ROLE_CATALOG =
        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY;
    public static final FwAuthLegacyAuthorizationMigration LEGACY_MIGRATION =
        Tables.FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION;

    public static final Field<UUID> NODE_ID = NODE.ID;
    public static final Field<UUID> NODE_TYPE_ID = NODE.TYPE_ID;
    public static final Field<String> NODE_NAME = NODE.NAME;
    public static final Field<String> NODE_STATUS = NODE.STATUS;
    public static final Field<UUID> NODE_OWNER_NODE_ID = NODE.OWNER_NODE_ID;
    public static final Field<UUID> NODE_PARENT_NODE_ID = NODE.PARENT_NODE_ID;
    public static final Field<String> NODE_DESCRIPTION = NODE.DESCRIPTION;
    public static final Field<Long> NODE_REVISION = NODE.REVISION;
    public static final Field<OffsetDateTime> NODE_CREATED_AT = NODE.CREATED_AT;
    public static final Field<OffsetDateTime> NODE_UPDATED_AT = NODE.UPDATED_AT;
    public static final Field<OffsetDateTime> NODE_DELETED_AT = NODE.DELETED_AT;
    public static final Field<OffsetDateTime> NODE_ARCHIVED_AT = NODE.ARCHIVED_AT;
    public static final Field<String> NODE_ARCHIVED_FROM_STATUS = NODE.ARCHIVED_FROM_STATUS;

    public static final Field<UUID> TYPE_ID = NODE_TYPE.ID;
    public static final Field<String> TYPE_NAMESPACE = NODE_TYPE.NAMESPACE;
    public static final Field<String> TYPE_CODE = NODE_TYPE.CODE;
    public static final Field<String> TYPE_NAME = NODE_TYPE.NAME;
    public static final Field<UUID> TYPE_REGISTERED_BY_NODE_ID = NODE_TYPE.REGISTERED_BY_NODE_ID;
    public static final Field<String> TYPE_STATUS = NODE_TYPE.STATUS;
    public static final Field<Integer> TYPE_SCHEMA_VERSION = NODE_TYPE.SCHEMA_VERSION;
    public static final Field<JSONB> TYPE_ATTRIBUTES_SCHEMA = NODE_TYPE.ATTRIBUTES_SCHEMA;
    public static final Field<JSONB> TYPE_RELATION_RULES = NODE_TYPE.RELATION_RULES;
    public static final Field<JSONB> TYPE_LIFECYCLE_RULES = NODE_TYPE.LIFECYCLE_RULES;
    public static final Field<JSONB> TYPE_PARENT_RULES = NODE_TYPE.PARENT_RULES;
    public static final Field<String> TYPE_DESCRIPTION = NODE_TYPE.DESCRIPTION;
    public static final Field<Long> TYPE_REVISION = NODE_TYPE.REVISION;
    public static final Field<OffsetDateTime> TYPE_CREATED_AT = NODE_TYPE.CREATED_AT;
    public static final Field<OffsetDateTime> TYPE_UPDATED_AT = NODE_TYPE.UPDATED_AT;

    public static final Field<UUID> ATTR_NODE_ID = NODE_ATTR.NODE_ID;
    public static final Field<JSONB> ATTR_ATTRIBUTES = NODE_ATTR.ATTRIBUTES;
    public static final Field<Long> ATTR_VERSION = NODE_ATTR.VERSION;
    public static final Field<OffsetDateTime> ATTR_UPDATED_AT = NODE_ATTR.UPDATED_AT;

    public static final Field<UUID> RELATION_ID = RELATION.ID;
    public static final Field<UUID> RELATION_SOURCE_NODE_ID = RELATION.SOURCE_NODE_ID;
    public static final Field<UUID> RELATION_SOURCE_NODE_TYPE_ID = RELATION.SOURCE_NODE_TYPE_ID;
    public static final Field<String> RELATION_TYPE = RELATION.RELATION_TYPE;
    public static final Field<UUID> RELATION_TARGET_NODE_ID = RELATION.TARGET_NODE_ID;
    public static final Field<UUID> RELATION_DECLARED_BY_NODE_ID = RELATION.DECLARED_BY_NODE_ID;
    public static final Field<String> RELATION_STATUS = RELATION.STATUS;
    public static final Field<JSONB> RELATION_UNIQUENESS_KEY = RELATION.UNIQUENESS_KEY;
    public static final Field<JSONB> RELATION_ATTRIBUTES = RELATION.ATTRIBUTES;
    public static final Field<Boolean> RELATION_ALLOW_SELF = RELATION.ALLOW_SELF;
    public static final Field<OffsetDateTime> RELATION_VALID_FROM = RELATION.VALID_FROM;
    public static final Field<OffsetDateTime> RELATION_VALID_UNTIL = RELATION.VALID_UNTIL;
    public static final Field<Long> RELATION_REVISION = RELATION.REVISION;
    public static final Field<OffsetDateTime> RELATION_CREATED_AT = RELATION.CREATED_AT;
    public static final Field<OffsetDateTime> RELATION_UPDATED_AT = RELATION.UPDATED_AT;

    public static final Field<UUID> AUDIT_ID = RELATION_AUDIT.ID;
    public static final Field<UUID> AUDIT_RELATION_ID = RELATION_AUDIT.RELATION_ID;
    public static final Field<String> AUDIT_ACTOR_KIND = RELATION_AUDIT.ACTOR_KIND;
    public static final Field<UUID> AUDIT_ACTOR_NODE_ID = RELATION_AUDIT.ACTOR_NODE_ID;
    public static final Field<UUID> AUDIT_DECLARED_BY_NODE_ID = RELATION_AUDIT.DECLARED_BY_NODE_ID;
    public static final Field<String> AUDIT_OPERATION = RELATION_AUDIT.OPERATION;
    public static final Field<String> AUDIT_DECISION = RELATION_AUDIT.DECISION;
    public static final Field<JSONB> AUDIT_DECISION_CONTEXT = RELATION_AUDIT.DECISION_CONTEXT;
    public static final Field<OffsetDateTime> AUDIT_OCCURRED_AT = RELATION_AUDIT.OCCURRED_AT;

    public static final Field<String> CATALOG_ROLE_KEY = PLATFORM_ROLE_CATALOG.ROLE_KEY;
    public static final Field<UUID> CATALOG_ROLE_NODE_ID = PLATFORM_ROLE_CATALOG.ROLE_NODE_ID;
    public static final Field<Integer> CATALOG_VERSION = PLATFORM_ROLE_CATALOG.CATALOG_VERSION;

    public static final Field<String> LEGACY_RECORD_TYPE = LEGACY_MIGRATION.RECORD_TYPE;
    public static final Field<UUID> LEGACY_ID = LEGACY_MIGRATION.LEGACY_ID;
    public static final Field<JSONB> LEGACY_RECORD = LEGACY_MIGRATION.LEGACY_RECORD;
    public static final Field<String> LEGACY_MIGRATION_STATUS = LEGACY_MIGRATION.MIGRATION_STATUS;
    public static final Field<UUID> LEGACY_CONVERTED_RELATION_ID = LEGACY_MIGRATION.CONVERTED_RELATION_ID;
    public static final Field<String> LEGACY_LAST_ERROR = LEGACY_MIGRATION.LAST_ERROR;
    public static final Field<OffsetDateTime> LEGACY_CAPTURED_AT = LEGACY_MIGRATION.CAPTURED_AT;
    public static final Field<OffsetDateTime> LEGACY_UPDATED_AT = LEGACY_MIGRATION.UPDATED_AT;

    /** {@code jsonb->>'key'} text extraction against an attributes column. */
    public static Field<String> attrText(Field<JSONB> attributes, String key) {
        return field("{0}->>{1}", String.class, attributes, inline(key));
    }

    /** {@code uuid::text} cast used when embedding ids in JSON uniqueness keys. */
    public static Field<String> uuidText(Field<UUID> id) {
        return field("{0}::text", String.class, id);
    }
}
