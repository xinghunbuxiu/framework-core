package io.framework.auth.internal.oauth;

/** Database-stable codes used by OAuth client lifecycle audit records. */
public final class OAuthClientAuditCodes {
    public static final String ACTOR_HUMAN = "HUMAN";
    public static final String ACTOR_SYSTEM = "SYSTEM";
    public static final String OPERATION_CREATE = "CREATE";
    public static final String OPERATION_ROTATE_SECRET = "ROTATE_SECRET";
    public static final String OPERATION_REVOKE = "REVOKE";
    public static final String REASON_ADMIN_CREATED = "ADMIN_CREATED";
    public static final String REASON_DYNAMIC_REGISTERED = "DYNAMIC_REGISTERED";
    public static final String REASON_ADMIN_ROTATED_SECRET = "ADMIN_ROTATED_SECRET";
    public static final String REASON_ADMIN_REVOKED = "ADMIN_REVOKED";

    private OAuthClientAuditCodes() {}
}
