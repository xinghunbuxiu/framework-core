package io.framework.core.auth.oauth;

import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.FwAuthOauthAccessToken;
import io.framework.core.jooq.tables.FwAuthOauthAuthorizationCode;
import io.framework.core.jooq.tables.FwAuthOauthClient;
import io.framework.core.jooq.tables.FwAuthOauthGrant;
import io.framework.core.jooq.tables.FwAuthOauthPendingAuthorization;
import io.framework.core.jooq.tables.FwAuthOauthRefreshToken;
import org.jooq.Field;
import org.jooq.JSONB;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Domain aliases over jOOQ-generated tables for OAuth persistence.
 * Schema source of truth: {@code ./scripts/jooq-codegen.sh} → {@code io.framework.core.jooq}.
 */
public final class OAuthAuthTables {
    private OAuthAuthTables() {}

    public static final FwAuthOauthClient CLIENT = Tables.FW_AUTH_OAUTH_CLIENT;
    public static final FwAuthOauthGrant GRANT = Tables.FW_AUTH_OAUTH_GRANT;
    public static final FwAuthOauthAuthorizationCode AUTHORIZATION_CODE =
        Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE;
    public static final FwAuthOauthAccessToken ACCESS_TOKEN = Tables.FW_AUTH_OAUTH_ACCESS_TOKEN;
    public static final FwAuthOauthRefreshToken REFRESH_TOKEN = Tables.FW_AUTH_OAUTH_REFRESH_TOKEN;
    public static final FwAuthOauthPendingAuthorization PENDING =
        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION;

    public static final Field<UUID> CLIENT_PK = CLIENT.ID;
    public static final Field<String> CLIENT_ID = CLIENT.CLIENT_ID;
    public static final Field<String> CLIENT_SECRET_HASH = CLIENT.CLIENT_SECRET_HASH;
    public static final Field<String> CLIENT_NAME = CLIENT.CLIENT_NAME;
    public static final Field<String> CLIENT_TYPE = CLIENT.CLIENT_TYPE;
    public static final Field<String> CLIENT_TOKEN_ENDPOINT_AUTH_METHOD =
        CLIENT.TOKEN_ENDPOINT_AUTH_METHOD;
    public static final Field<JSONB> CLIENT_REDIRECT_URIS = CLIENT.REDIRECT_URIS;
    public static final Field<JSONB> CLIENT_GRANT_TYPES = CLIENT.GRANT_TYPES;
    public static final Field<JSONB> CLIENT_RESPONSE_TYPES = CLIENT.RESPONSE_TYPES;
    public static final Field<JSONB> CLIENT_ALLOWED_SCOPES = CLIENT.ALLOWED_SCOPES;
    public static final Field<JSONB> CLIENT_ALLOWED_RESOURCES = CLIENT.ALLOWED_RESOURCES;
    public static final Field<String> CLIENT_STATUS = CLIENT.STATUS;
    public static final Field<Long> CLIENT_REVISION = CLIENT.REVISION;
    public static final Field<UUID> CLIENT_CREATED_BY_HUMAN_NODE_ID = CLIENT.CREATED_BY_HUMAN_NODE_ID;
    public static final Field<OffsetDateTime> CLIENT_CREATED_AT = CLIENT.CREATED_AT;
    public static final Field<OffsetDateTime> CLIENT_UPDATED_AT = CLIENT.UPDATED_AT;
    public static final Field<OffsetDateTime> CLIENT_REVOKED_AT = CLIENT.REVOKED_AT;

    public static final Field<UUID> GRANT_ID = GRANT.ID;
    public static final Field<String> GRANT_CLIENT_ID = GRANT.CLIENT_ID;
    public static final Field<UUID> GRANT_HUMAN_NODE_ID = GRANT.HUMAN_NODE_ID;
    public static final Field<UUID> GRANT_HUMAN_SESSION_ID = GRANT.HUMAN_SESSION_ID;
    public static final Field<String> GRANT_RESOURCE_URI = GRANT.RESOURCE_URI;
    public static final Field<JSONB> GRANT_SCOPES = GRANT.SCOPES;
    public static final Field<String> GRANT_STATUS = GRANT.STATUS;
    public static final Field<OffsetDateTime> GRANT_EXPIRES_AT = GRANT.EXPIRES_AT;
    public static final Field<OffsetDateTime> GRANT_REVOKED_AT = GRANT.REVOKED_AT;

    public static final Field<UUID> CODE_ID = AUTHORIZATION_CODE.ID;
    public static final Field<String> CODE_HASH = AUTHORIZATION_CODE.CODE_HASH;
    public static final Field<UUID> CODE_GRANT_ID = AUTHORIZATION_CODE.GRANT_ID;
    public static final Field<String> CODE_CLIENT_ID = AUTHORIZATION_CODE.CLIENT_ID;
    public static final Field<String> CODE_REDIRECT_URI = AUTHORIZATION_CODE.REDIRECT_URI;
    public static final Field<String> CODE_CHALLENGE = AUTHORIZATION_CODE.CODE_CHALLENGE;
    public static final Field<String> CODE_CHALLENGE_METHOD = AUTHORIZATION_CODE.CODE_CHALLENGE_METHOD;
    public static final Field<String> CODE_RESOURCE_URI = AUTHORIZATION_CODE.RESOURCE_URI;
    public static final Field<JSONB> CODE_SCOPES = AUTHORIZATION_CODE.SCOPES;
    public static final Field<OffsetDateTime> CODE_EXPIRES_AT = AUTHORIZATION_CODE.EXPIRES_AT;
    public static final Field<OffsetDateTime> CODE_CONSUMED_AT = AUTHORIZATION_CODE.CONSUMED_AT;

    public static final Field<UUID> ACCESS_ID = ACCESS_TOKEN.ID;
    public static final Field<String> ACCESS_TOKEN_HASH = ACCESS_TOKEN.TOKEN_HASH;
    public static final Field<UUID> ACCESS_GRANT_ID = ACCESS_TOKEN.GRANT_ID;
    public static final Field<String> ACCESS_CLIENT_ID = ACCESS_TOKEN.CLIENT_ID;
    public static final Field<UUID> ACCESS_HUMAN_NODE_ID = ACCESS_TOKEN.HUMAN_NODE_ID;
    public static final Field<UUID> ACCESS_HUMAN_SESSION_ID = ACCESS_TOKEN.HUMAN_SESSION_ID;
    public static final Field<String> ACCESS_RESOURCE_URI = ACCESS_TOKEN.RESOURCE_URI;
    public static final Field<JSONB> ACCESS_SCOPES = ACCESS_TOKEN.SCOPES;
    public static final Field<OffsetDateTime> ACCESS_EXPIRES_AT = ACCESS_TOKEN.EXPIRES_AT;
    public static final Field<OffsetDateTime> ACCESS_REVOKED_AT = ACCESS_TOKEN.REVOKED_AT;

    public static final Field<UUID> REFRESH_ID = REFRESH_TOKEN.ID;
    public static final Field<String> REFRESH_TOKEN_HASH = REFRESH_TOKEN.TOKEN_HASH;
    public static final Field<UUID> REFRESH_FAMILY_ID = REFRESH_TOKEN.FAMILY_ID;
    public static final Field<UUID> REFRESH_GRANT_ID = REFRESH_TOKEN.GRANT_ID;
    public static final Field<String> REFRESH_CLIENT_ID = REFRESH_TOKEN.CLIENT_ID;
    public static final Field<UUID> REFRESH_HUMAN_NODE_ID = REFRESH_TOKEN.HUMAN_NODE_ID;
    public static final Field<UUID> REFRESH_HUMAN_SESSION_ID = REFRESH_TOKEN.HUMAN_SESSION_ID;
    public static final Field<OffsetDateTime> REFRESH_EXPIRES_AT = REFRESH_TOKEN.EXPIRES_AT;
    public static final Field<OffsetDateTime> REFRESH_CONSUMED_AT = REFRESH_TOKEN.CONSUMED_AT;
    public static final Field<OffsetDateTime> REFRESH_REVOKED_AT = REFRESH_TOKEN.REVOKED_AT;
    public static final Field<UUID> REFRESH_REPLACED_BY_ID = REFRESH_TOKEN.REPLACED_BY_ID;

    public static final Field<UUID> PENDING_ID = PENDING.ID;
    public static final Field<String> PENDING_CLIENT_ID = PENDING.CLIENT_ID;
    public static final Field<UUID> PENDING_HUMAN_NODE_ID = PENDING.HUMAN_NODE_ID;
    public static final Field<UUID> PENDING_HUMAN_SESSION_ID = PENDING.HUMAN_SESSION_ID;
    public static final Field<String> PENDING_REDIRECT_URI = PENDING.REDIRECT_URI;
    public static final Field<String> PENDING_RESOURCE_URI = PENDING.RESOURCE_URI;
    public static final Field<JSONB> PENDING_SCOPES = PENDING.SCOPES;
    public static final Field<String> PENDING_CODE_CHALLENGE = PENDING.CODE_CHALLENGE;
    public static final Field<String> PENDING_CODE_CHALLENGE_METHOD = PENDING.CODE_CHALLENGE_METHOD;
    public static final Field<String> PENDING_STATE_VALUE = PENDING.STATE_VALUE;
    public static final Field<String> PENDING_CSRF_TOKEN_HASH = PENDING.CSRF_TOKEN_HASH;
    public static final Field<String> PENDING_STATUS = PENDING.STATUS;
    public static final Field<OffsetDateTime> PENDING_EXPIRES_AT = PENDING.EXPIRES_AT;
    public static final Field<OffsetDateTime> PENDING_DECIDED_AT = PENDING.DECIDED_AT;

    public static final long GRANT_TTL_DAYS = 30;
}
