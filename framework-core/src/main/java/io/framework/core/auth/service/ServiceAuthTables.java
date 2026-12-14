package io.framework.core.auth.service;

import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.FwAuthClientCredential;
import org.jooq.Field;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Domain aliases over jOOQ-generated tables for SERVICE client credential persistence.
 * Schema source of truth: {@code ./scripts/jooq-codegen.sh} → {@code io.framework.core.jooq}.
 */
public final class ServiceAuthTables {
    private ServiceAuthTables() {}

    public static final FwAuthClientCredential CLIENT_CREDENTIAL = Tables.FW_AUTH_CLIENT_CREDENTIAL;

    public static final Field<UUID> ID = CLIENT_CREDENTIAL.ID;
    public static final Field<String> CLIENT_ID = CLIENT_CREDENTIAL.CLIENT_ID;
    public static final Field<String> SECRET_HASH = CLIENT_CREDENTIAL.SECRET_HASH;
    public static final Field<UUID> INSTANCE_NODE_ID = CLIENT_CREDENTIAL.INSTANCE_NODE_ID;
    public static final Field<UUID> IDENTITY_NODE_ID = CLIENT_CREDENTIAL.IDENTITY_NODE_ID;
    public static final Field<UUID> APP_NODE_ID = CLIENT_CREDENTIAL.APP_NODE_ID;
    public static final Field<Long> APP_REVISION = CLIENT_CREDENTIAL.APP_REVISION;
    public static final Field<Long> INSTANCE_REVISION = CLIENT_CREDENTIAL.INSTANCE_REVISION;
    public static final Field<Long> IDENTITY_REVISION = CLIENT_CREDENTIAL.IDENTITY_REVISION;
    public static final Field<String> STATUS = CLIENT_CREDENTIAL.STATUS;
    public static final Field<Long> REVISION = CLIENT_CREDENTIAL.REVISION;
    public static final Field<OffsetDateTime> EXPIRES_AT = CLIENT_CREDENTIAL.EXPIRES_AT;
    public static final Field<OffsetDateTime> REVOKED_AT = CLIENT_CREDENTIAL.REVOKED_AT;
    public static final Field<OffsetDateTime> CREATED_AT = CLIENT_CREDENTIAL.CREATED_AT;
    public static final Field<OffsetDateTime> UPDATED_AT = CLIENT_CREDENTIAL.UPDATED_AT;
}
