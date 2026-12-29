package io.framework.core.auth.authorization;

/**
 * Protocol-stable authorization domain codes (relation types, node type identity, actor kinds)
 * used by App/Human Framework authorization checks.
 */
public final class AuthorizationCodes {
    private AuthorizationCodes() {}

    public static final String ACTOR_SERVICE = "SERVICE";

    public static final String NODE_TYPE_NAMESPACE_SYS = "SYS";
    public static final String NODE_TYPE_APP = "APP";
    public static final String NODE_TYPE_APP_INSTANCE = "APP_INSTANCE";
    public static final String NODE_TYPE_SERVICE_IDENTITY = "SERVICE_IDENTITY";

    public static final String SYS_INSTANCE_OF_APP = "SYS.INSTANCE_OF_APP";
    public static final String SYS_INSTANCE_USES_IDENTITY = "SYS.INSTANCE_USES_IDENTITY";
    public static final String SYS_APP_SERVICE_IDENTITY = "SYS.APP_SERVICE_IDENTITY";

    public static final String APP_REQUESTS_ACTION = "APP.REQUESTS_ACTION";
    public static final String APP_GRANTS_ACTION = "APP.GRANTS_ACTION";
    public static final String APP_SUSPENDED = "APP.SUSPENDED";

    public static final String AUTH_MEMBER_OF = "AUTH.MEMBER_OF";
    public static final String AUTH_GRANTS_ACTION = "AUTH.GRANTS_ACTION";

    public static final String ATTR_ACTION_ID = "actionId";
    public static final String ATTR_MANIFEST_VERSION = "manifestVersion";
    public static final String ATTR_MANIFEST_HASH = "manifestHash";
    public static final String ATTR_REQUEST_RELATION_ID = "requestRelationId";
}
