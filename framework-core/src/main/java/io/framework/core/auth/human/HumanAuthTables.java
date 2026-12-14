package io.framework.core.auth.human;

import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/** Typed jOOQ table/field handles for HUMAN auth persistence. */
public final class HumanAuthTables {
    private HumanAuthTables() {}

    public static final Table<Record> CREDENTIAL = table(name("fw_auth_human_credential"));
    public static final Table<Record> SESSION = table(name("fw_auth_human_session"));
    public static final Table<Record> REFRESH_TOKEN = table(name("fw_auth_human_refresh_token"));
    public static final Table<Record> NODE = table(name("fw_node"));

    public static final Field<UUID> CREDENTIAL_ID = field(name("id"), UUID.class);
    public static final Field<UUID> CREDENTIAL_IDENTITY_NODE_ID =
        field(name("human_identity_node_id"), UUID.class);
    public static final Field<String> CREDENTIAL_TYPE = field(name("credential_type"), String.class);
    public static final Field<String> CREDENTIAL_IDENTIFIER = field(name("identifier"), String.class);
    public static final Field<String> CREDENTIAL_NORMALIZED_IDENTIFIER =
        field(name("normalized_identifier"), String.class);
    public static final Field<String> CREDENTIAL_PASSWORD_HASH = field(name("password_hash"), String.class);
    public static final Field<String> CREDENTIAL_STATUS = field(name("status"), String.class);
    public static final Field<Long> CREDENTIAL_REVISION = field(name("revision"), Long.class);
    public static final Field<Integer> CREDENTIAL_FAILED_ATTEMPTS =
        field(name("failed_attempts"), Integer.class);
    public static final Field<OffsetDateTime> CREDENTIAL_LOCKED_UNTIL =
        field(name("locked_until"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> CREDENTIAL_LAST_AUTHENTICATED_AT =
        field(name("last_authenticated_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> CREDENTIAL_CREATED_AT =
        field(name("created_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> CREDENTIAL_UPDATED_AT =
        field(name("updated_at"), OffsetDateTime.class);

    public static final Field<UUID> SESSION_ID = field(name("id"), UUID.class);
    public static final Field<UUID> SESSION_IDENTITY_NODE_ID =
        field(name("human_identity_node_id"), UUID.class);
    public static final Field<UUID> SESSION_CREDENTIAL_ID = field(name("human_credential_id"), UUID.class);
    public static final Field<Long> SESSION_IDENTITY_REVISION = field(name("identity_revision"), Long.class);
    public static final Field<Long> SESSION_CREDENTIAL_REVISION =
        field(name("credential_revision"), Long.class);
    public static final Field<String> SESSION_STATUS = field(name("status"), String.class);
    public static final Field<OffsetDateTime> SESSION_EXPIRES_AT =
        field(name("expires_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> SESSION_REVOKED_AT =
        field(name("revoked_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> SESSION_UPDATED_AT =
        field(name("updated_at"), OffsetDateTime.class);

    public static final Field<UUID> REFRESH_ID = field(name("id"), UUID.class);
    public static final Field<UUID> REFRESH_SESSION_ID = field(name("session_id"), UUID.class);
    public static final Field<String> REFRESH_TOKEN_HASH = field(name("token_hash"), String.class);
    public static final Field<String> REFRESH_STATUS = field(name("status"), String.class);
    public static final Field<OffsetDateTime> REFRESH_EXPIRES_AT =
        field(name("expires_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> REFRESH_CONSUMED_AT =
        field(name("consumed_at"), OffsetDateTime.class);
    public static final Field<UUID> REFRESH_REPLACED_BY_ID = field(name("replaced_by_id"), UUID.class);

    public static final Field<UUID> NODE_ID = field(name("id"), UUID.class);
    public static final Field<String> NODE_STATUS = field(name("status"), String.class);
    public static final Field<Long> NODE_REVISION = field(name("revision"), Long.class);

    /** fw_node.status required for an identity to authenticate or hold a session. */
    public static final String IDENTITY_NODE_ACTIVE = "ACTIVE";
}
