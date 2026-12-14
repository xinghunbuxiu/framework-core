package io.framework.core.auth.oauth;

import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/** Typed jOOQ table/field handles for OAuth persistence. */
public final class OAuthAuthTables {
    private OAuthAuthTables() {}

    public static final Table<Record> CLIENT = table(name("fw_auth_oauth_client"));
    public static final Table<Record> GRANT = table(name("fw_auth_oauth_grant"));
    public static final Table<Record> AUTHORIZATION_CODE = table(name("fw_auth_oauth_authorization_code"));
    public static final Table<Record> ACCESS_TOKEN = table(name("fw_auth_oauth_access_token"));
    public static final Table<Record> REFRESH_TOKEN = table(name("fw_auth_oauth_refresh_token"));
    public static final Table<Record> PENDING = table(name("fw_auth_oauth_pending_authorization"));

    public static final Field<UUID> CLIENT_PK = field(name("id"), UUID.class);
    public static final Field<String> CLIENT_ID = field(name("client_id"), String.class);
    public static final Field<String> CLIENT_SECRET_HASH = field(name("client_secret_hash"), String.class);
    public static final Field<String> CLIENT_NAME = field(name("client_name"), String.class);
    public static final Field<String> CLIENT_TYPE = field(name("client_type"), String.class);
    public static final Field<String> CLIENT_TOKEN_ENDPOINT_AUTH_METHOD =
        field(name("token_endpoint_auth_method"), String.class);
    public static final Field<JSONB> CLIENT_REDIRECT_URIS = field(name("redirect_uris"), JSONB.class);
    public static final Field<JSONB> CLIENT_GRANT_TYPES = field(name("grant_types"), JSONB.class);
    public static final Field<JSONB> CLIENT_RESPONSE_TYPES = field(name("response_types"), JSONB.class);
    public static final Field<JSONB> CLIENT_ALLOWED_SCOPES = field(name("allowed_scopes"), JSONB.class);
    public static final Field<JSONB> CLIENT_ALLOWED_RESOURCES = field(name("allowed_resources"), JSONB.class);
    public static final Field<String> CLIENT_STATUS = field(name("status"), String.class);
    public static final Field<Long> CLIENT_REVISION = field(name("revision"), Long.class);
    public static final Field<UUID> CLIENT_CREATED_BY_HUMAN_NODE_ID =
        field(name("created_by_human_node_id"), UUID.class);
    public static final Field<OffsetDateTime> CLIENT_CREATED_AT =
        field(name("created_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> CLIENT_UPDATED_AT =
        field(name("updated_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> CLIENT_REVOKED_AT =
        field(name("revoked_at"), OffsetDateTime.class);

    public static final Field<UUID> GRANT_ID = field(name("id"), UUID.class);
    public static final Field<String> GRANT_CLIENT_ID = field(name("client_id"), String.class);
    public static final Field<UUID> GRANT_HUMAN_NODE_ID = field(name("human_node_id"), UUID.class);
    public static final Field<UUID> GRANT_HUMAN_SESSION_ID = field(name("human_session_id"), UUID.class);
    public static final Field<String> GRANT_RESOURCE_URI = field(name("resource_uri"), String.class);
    public static final Field<JSONB> GRANT_SCOPES = field(name("scopes"), JSONB.class);
    public static final Field<String> GRANT_STATUS = field(name("status"), String.class);
    public static final Field<OffsetDateTime> GRANT_EXPIRES_AT =
        field(name("expires_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> GRANT_REVOKED_AT =
        field(name("revoked_at"), OffsetDateTime.class);

    public static final Field<UUID> CODE_ID = field(name("id"), UUID.class);
    public static final Field<String> CODE_HASH = field(name("code_hash"), String.class);
    public static final Field<UUID> CODE_GRANT_ID = field(name("grant_id"), UUID.class);
    public static final Field<String> CODE_CLIENT_ID = field(name("client_id"), String.class);
    public static final Field<String> CODE_REDIRECT_URI = field(name("redirect_uri"), String.class);
    public static final Field<String> CODE_CHALLENGE = field(name("code_challenge"), String.class);
    public static final Field<String> CODE_CHALLENGE_METHOD =
        field(name("code_challenge_method"), String.class);
    public static final Field<String> CODE_RESOURCE_URI = field(name("resource_uri"), String.class);
    public static final Field<JSONB> CODE_SCOPES = field(name("scopes"), JSONB.class);
    public static final Field<OffsetDateTime> CODE_EXPIRES_AT =
        field(name("expires_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> CODE_CONSUMED_AT =
        field(name("consumed_at"), OffsetDateTime.class);

    public static final Field<UUID> ACCESS_ID = field(name("id"), UUID.class);
    public static final Field<String> ACCESS_TOKEN_HASH = field(name("token_hash"), String.class);
    public static final Field<UUID> ACCESS_GRANT_ID = field(name("grant_id"), UUID.class);
    public static final Field<String> ACCESS_CLIENT_ID = field(name("client_id"), String.class);
    public static final Field<UUID> ACCESS_HUMAN_NODE_ID = field(name("human_node_id"), UUID.class);
    public static final Field<UUID> ACCESS_HUMAN_SESSION_ID = field(name("human_session_id"), UUID.class);
    public static final Field<String> ACCESS_RESOURCE_URI = field(name("resource_uri"), String.class);
    public static final Field<JSONB> ACCESS_SCOPES = field(name("scopes"), JSONB.class);
    public static final Field<OffsetDateTime> ACCESS_EXPIRES_AT =
        field(name("expires_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> ACCESS_REVOKED_AT =
        field(name("revoked_at"), OffsetDateTime.class);

    public static final Field<UUID> REFRESH_ID = field(name("id"), UUID.class);
    public static final Field<String> REFRESH_TOKEN_HASH = field(name("token_hash"), String.class);
    public static final Field<UUID> REFRESH_FAMILY_ID = field(name("family_id"), UUID.class);
    public static final Field<UUID> REFRESH_GRANT_ID = field(name("grant_id"), UUID.class);
    public static final Field<String> REFRESH_CLIENT_ID = field(name("client_id"), String.class);
    public static final Field<UUID> REFRESH_HUMAN_NODE_ID = field(name("human_node_id"), UUID.class);
    public static final Field<UUID> REFRESH_HUMAN_SESSION_ID =
        field(name("human_session_id"), UUID.class);
    public static final Field<OffsetDateTime> REFRESH_EXPIRES_AT =
        field(name("expires_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> REFRESH_CONSUMED_AT =
        field(name("consumed_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> REFRESH_REVOKED_AT =
        field(name("revoked_at"), OffsetDateTime.class);
    public static final Field<UUID> REFRESH_REPLACED_BY_ID = field(name("replaced_by_id"), UUID.class);

    public static final Field<UUID> PENDING_ID = field(name("id"), UUID.class);
    public static final Field<String> PENDING_CLIENT_ID = field(name("client_id"), String.class);
    public static final Field<UUID> PENDING_HUMAN_NODE_ID = field(name("human_node_id"), UUID.class);
    public static final Field<UUID> PENDING_HUMAN_SESSION_ID =
        field(name("human_session_id"), UUID.class);
    public static final Field<String> PENDING_REDIRECT_URI = field(name("redirect_uri"), String.class);
    public static final Field<String> PENDING_RESOURCE_URI = field(name("resource_uri"), String.class);
    public static final Field<JSONB> PENDING_SCOPES = field(name("scopes"), JSONB.class);
    public static final Field<String> PENDING_CODE_CHALLENGE = field(name("code_challenge"), String.class);
    public static final Field<String> PENDING_CODE_CHALLENGE_METHOD =
        field(name("code_challenge_method"), String.class);
    public static final Field<String> PENDING_STATE_VALUE = field(name("state_value"), String.class);
    public static final Field<String> PENDING_CSRF_TOKEN_HASH = field(name("csrf_token_hash"), String.class);
    public static final Field<String> PENDING_STATUS = field(name("status"), String.class);
    public static final Field<OffsetDateTime> PENDING_EXPIRES_AT =
        field(name("expires_at"), OffsetDateTime.class);
    public static final Field<OffsetDateTime> PENDING_DECIDED_AT =
        field(name("decided_at"), OffsetDateTime.class);

    public static final long GRANT_TTL_DAYS = 30;
}
