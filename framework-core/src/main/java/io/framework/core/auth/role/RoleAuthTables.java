package io.framework.core.auth.role;

import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.FwNode;
import org.jooq.Field;

import java.util.UUID;

/**
 * Domain aliases over jOOQ-generated tables for AUTH role Node lookups.
 * Schema source of truth: {@code ./scripts/jooq-codegen.sh} → {@code io.framework.core.jooq}.
 */
public final class RoleAuthTables {
    private RoleAuthTables() {}

    public static final FwNode NODE = Tables.FW_NODE;

    public static final Field<UUID> NODE_ID = NODE.ID;
    public static final Field<UUID> NODE_TYPE_ID = NODE.TYPE_ID;
    public static final Field<String> NODE_STATUS = NODE.STATUS;

    /** fw_node.status required for HUMAN identities and AUTH roles used in membership/grants. */
    public static final String NODE_ACTIVE = "ACTIVE";
}
