package io.framework.core.auth.service;

import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/** Typed jOOQ table/field handles for SERVICE client credential persistence. */
public final class ServiceAuthTables {
    private ServiceAuthTables() {}

    public static final Table<Record> CLIENT_CREDENTIAL = table(name("fw_auth_client_credential"));

    public static final Field<UUID> ID = field(name("id"), UUID.class);
    public static final Field<String> CLIENT_ID = field(name("client_id"), String.class);
    public static final Field<String> SECRET_HASH = field(name("secret_hash"), String.class);
    public static final Field<UUID> INSTANCE_NODE_ID = field(name("instance_node_id"), UUID.class);
    public static final Field<UUID> IDENTITY_NODE_ID = field(name("identity_node_id"), UUID.class);
    public static final Field<UUID> APP_NODE_ID = field(name("app_node_id"), UUID.class);
    public static final Field<Long> APP_REVISION = field(name("app_revision"), Long.class);
    public static final Field<Long> INSTANCE_REVISION = field(name("instance_revision"), Long.class);
    public static final Field<Long> IDENTITY_REVISION = field(name("identity_revision"), Long.class);
    public static final Field<String> STATUS = field(name("status"), String.class);
    public static final Field<Long> REVISION = field(name("revision"), Long.class);
    public static final Field<OffsetDateTime> EXPIRES_AT = field(name("expires_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> REVOKED_AT = field(name("revoked_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> CREATED_AT = field(name("created_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> UPDATED_AT = field(name("updated_at"), OffsetDateTime.class);
}
