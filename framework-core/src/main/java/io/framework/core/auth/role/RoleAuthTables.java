package io.framework.core.auth.role;

import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/** Typed jOOQ table/field handles for AUTH role Node lookups. */
public final class RoleAuthTables {
    private RoleAuthTables() {}

    public static final Table<Record> NODE = table(name("fw_node"));

    public static final Field<UUID> NODE_ID = field(name("id"), UUID.class);
    public static final Field<UUID> NODE_TYPE_ID = field(name("type_id"), UUID.class);
    public static final Field<String> NODE_STATUS = field(name("status"), String.class);

    /** fw_node.status required for HUMAN identities and AUTH roles used in membership/grants. */
    public static final String NODE_ACTIVE = "ACTIVE";
}
