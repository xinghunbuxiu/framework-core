package io.framework.core.auth.human;

import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.FwAuthHumanCredential;
import io.framework.core.jooq.tables.FwAuthHumanRefreshToken;
import io.framework.core.jooq.tables.FwAuthHumanSession;
import io.framework.core.jooq.tables.FwNode;
import org.jooq.Field;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Domain aliases over jOOQ-generated tables for HUMAN auth persistence.
 * Schema source of truth: {@code ./scripts/jooq-codegen.sh} → {@code io.framework.core.jooq}.
 */
public final class HumanAuthTables {
    private HumanAuthTables() {}

    public static final FwAuthHumanCredential CREDENTIAL = Tables.FW_AUTH_HUMAN_CREDENTIAL;
    public static final FwAuthHumanSession SESSION = Tables.FW_AUTH_HUMAN_SESSION;
    public static final FwAuthHumanRefreshToken REFRESH_TOKEN = Tables.FW_AUTH_HUMAN_REFRESH_TOKEN;
    public static final FwNode NODE = Tables.FW_NODE;

    public static final Field<UUID> CREDENTIAL_ID = CREDENTIAL.ID;
    public static final Field<UUID> CREDENTIAL_IDENTITY_NODE_ID = CREDENTIAL.HUMAN_IDENTITY_NODE_ID;
    public static final Field<String> CREDENTIAL_TYPE = CREDENTIAL.CREDENTIAL_TYPE;
    public static final Field<String> CREDENTIAL_IDENTIFIER = CREDENTIAL.IDENTIFIER;
    public static final Field<String> CREDENTIAL_NORMALIZED_IDENTIFIER = CREDENTIAL.NORMALIZED_IDENTIFIER;
    public static final Field<String> CREDENTIAL_PASSWORD_HASH = CREDENTIAL.PASSWORD_HASH;
    public static final Field<String> CREDENTIAL_STATUS = CREDENTIAL.STATUS;
    public static final Field<Long> CREDENTIAL_REVISION = CREDENTIAL.REVISION;
    public static final Field<Integer> CREDENTIAL_FAILED_ATTEMPTS = CREDENTIAL.FAILED_ATTEMPTS;
    public static final Field<OffsetDateTime> CREDENTIAL_LOCKED_UNTIL = CREDENTIAL.LOCKED_UNTIL;
    public static final Field<OffsetDateTime> CREDENTIAL_LAST_AUTHENTICATED_AT =
        CREDENTIAL.LAST_AUTHENTICATED_AT;
    public static final Field<OffsetDateTime> CREDENTIAL_CREATED_AT = CREDENTIAL.CREATED_AT;
    public static final Field<OffsetDateTime> CREDENTIAL_UPDATED_AT = CREDENTIAL.UPDATED_AT;

    public static final Field<UUID> SESSION_ID = SESSION.ID;
    public static final Field<UUID> SESSION_IDENTITY_NODE_ID = SESSION.HUMAN_IDENTITY_NODE_ID;
    public static final Field<UUID> SESSION_CREDENTIAL_ID = SESSION.HUMAN_CREDENTIAL_ID;
    public static final Field<Long> SESSION_IDENTITY_REVISION = SESSION.IDENTITY_REVISION;
    public static final Field<Long> SESSION_CREDENTIAL_REVISION = SESSION.CREDENTIAL_REVISION;
    public static final Field<String> SESSION_STATUS = SESSION.STATUS;
    public static final Field<OffsetDateTime> SESSION_EXPIRES_AT = SESSION.EXPIRES_AT;
    public static final Field<OffsetDateTime> SESSION_REVOKED_AT = SESSION.REVOKED_AT;
    public static final Field<OffsetDateTime> SESSION_UPDATED_AT = SESSION.UPDATED_AT;

    public static final Field<UUID> REFRESH_ID = REFRESH_TOKEN.ID;
    public static final Field<UUID> REFRESH_SESSION_ID = REFRESH_TOKEN.SESSION_ID;
    public static final Field<String> REFRESH_TOKEN_HASH = REFRESH_TOKEN.TOKEN_HASH;
    public static final Field<String> REFRESH_STATUS = REFRESH_TOKEN.STATUS;
    public static final Field<OffsetDateTime> REFRESH_EXPIRES_AT = REFRESH_TOKEN.EXPIRES_AT;
    public static final Field<OffsetDateTime> REFRESH_CONSUMED_AT = REFRESH_TOKEN.CONSUMED_AT;
    public static final Field<UUID> REFRESH_REPLACED_BY_ID = REFRESH_TOKEN.REPLACED_BY_ID;

    public static final Field<UUID> NODE_ID = NODE.ID;
    public static final Field<String> NODE_STATUS = NODE.STATUS;
    public static final Field<Long> NODE_REVISION = NODE.REVISION;

    /** fw_node.status required for an identity to authenticate or hold a session. */
    public static final String IDENTITY_NODE_ACTIVE = "ACTIVE";
}
