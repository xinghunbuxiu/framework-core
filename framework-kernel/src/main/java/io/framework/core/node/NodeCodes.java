package io.framework.core.node;

/**
 * Protocol-stable node-domain codes (namespaces, type codes, relation types, audit vocabulary) used
 * by Node lifecycle and relation services.
 */
public final class NodeCodes {
    private NodeCodes() {}

    public static final String NAMESPACE_SYS = "SYS";

    public static final String TYPE_PLATFORM = "PLATFORM";
    public static final String TYPE_APP = "APP";
    public static final String TYPE_APP_INSTANCE = "APP_INSTANCE";
    public static final String TYPE_SERVICE_IDENTITY = "SERVICE_IDENTITY";
    public static final String TYPE_HUMAN_IDENTITY = "HUMAN_IDENTITY";
    public static final String TYPE_AUTH = "AUTH";
    public static final String TYPE_PLUGIN = "PLUGIN";
    public static final String PLUGIN_NODE_TYPE_PATH = NAMESPACE_SYS + "/" + TYPE_PLUGIN;
    public static final String TYPE_SECRET = "SECRET";
    public static final String SECRET_NODE_TYPE_PATH = NAMESPACE_SYS + "/" + TYPE_SECRET;
    public static final String TYPE_AUTH_ROLE = "AUTH_ROLE";

    public static final String SYS_APP_SERVICE_IDENTITY = "SYS.APP_SERVICE_IDENTITY";
    public static final String SYS_INSTANCE_OF_APP = "SYS.INSTANCE_OF_APP";
    public static final String SYS_INSTANCE_USES_IDENTITY = "SYS.INSTANCE_USES_IDENTITY";

    public static final String APP_REQUESTS_ACTION = "APP.REQUESTS_ACTION";
    public static final String APP_GRANTS_ACTION = "APP.GRANTS_ACTION";
    public static final String APP_SUSPENDED = "APP.SUSPENDED";

    public static final String AUTH_MEMBER_OF = "AUTH.MEMBER_OF";
    public static final String AUTH_GRANTS_ACTION = "AUTH.GRANTS_ACTION";

    public static final String PLUGIN_SERVICE_GRANT_CREATE = "plugin.service-grant.create";
    public static final String PLUGIN_SERVICE_GRANT_REVOKE = "plugin.service-grant.revoke";
    public static final String PLUGIN_SERVICE_GRANT_REGRANT = "plugin.service-grant.regrant";
    public static final String PLUGIN_SERVICE_GRANT_GET = "plugin.service-grant.get";
    public static final String PLUGIN_INSTALLATION_LIST = "plugin.installation.list";
    public static final String PLUGIN_INSTALLATION_GET = "plugin.installation.get";
    public static final String PLUGIN_RUNTIME_DISABLE = "plugin.runtime.disable";
    public static final String PLUGIN_RUNTIME_CLEANUP_RETRY = "plugin.runtime.cleanup.retry";
    public static final String PLUGIN_INSTALLATION_UNINSTALL = "plugin.installation.uninstall";
    public static final String PLUGIN_RUNTIME_ENABLE = "plugin.runtime.enable";
    public static final String PLUGIN_INSTALLATION_INSTALL = "plugin.installation.install";
    public static final String PLUGIN_INSTALLATION_RELEASES_LIST =
            "plugin.installation.releases.list";
    public static final String PLUGIN_PUBLISHER_KEY_REGISTER = "plugin.publisher-key.register";
    public static final String PLUGIN_PUBLISHER_KEY_LIST = "plugin.publisher-key.list";
    public static final String PLUGIN_PUBLISHER_KEY_REVOKE = "plugin.publisher-key.revoke";
    public static final String PLUGIN_DOCS_LIST = "plugin.docs.list";
    public static final String PLUGIN_DOCS_GET = "plugin.docs.get";

    public static final String SECRET_REF_REGISTER = "secret.ref.register";
    public static final String SECRET_REF_LIST = "secret.ref.list";
    public static final String SECRET_REF_GET = "secret.ref.get";
    public static final String SECRET_MATERIAL_PUT = "secret.material.put";
    public static final String SECRET_MATERIAL_REENCRYPT = "secret.material.reencrypt";
    public static final String SECRET_KEY_RING_STATUS = "secret.key-ring.status";

    public static java.util.List<String> secretAdministrationActionIds() {
        return java.util.List.of(
                SECRET_REF_REGISTER,
                SECRET_REF_LIST,
                SECRET_REF_GET,
                SECRET_MATERIAL_PUT,
                SECRET_MATERIAL_REENCRYPT,
                SECRET_KEY_RING_STATUS);
    }

    public static java.util.List<String> pluginServiceGrantActionIds() {
        return java.util.List.of(
                PLUGIN_SERVICE_GRANT_CREATE,
                PLUGIN_SERVICE_GRANT_REVOKE,
                PLUGIN_SERVICE_GRANT_REGRANT,
                PLUGIN_SERVICE_GRANT_GET);
    }

    public static java.util.List<String> pluginInstallationReadActionIds() {
        return java.util.List.of(PLUGIN_INSTALLATION_LIST, PLUGIN_INSTALLATION_GET);
    }

    public static java.util.List<String> pluginDocsActionIds() {
        return java.util.List.of(PLUGIN_DOCS_LIST, PLUGIN_DOCS_GET);
    }

    public static java.util.List<String> pluginRuntimeLifecycleActionIds() {
        return java.util.List.of(
                PLUGIN_RUNTIME_DISABLE,
                PLUGIN_RUNTIME_CLEANUP_RETRY,
                PLUGIN_INSTALLATION_UNINSTALL,
                PLUGIN_RUNTIME_ENABLE);
    }

    public static java.util.List<String> pluginInstallationWriteActionIds() {
        return java.util.List.of(PLUGIN_INSTALLATION_INSTALL, PLUGIN_INSTALLATION_RELEASES_LIST);
    }

    public static java.util.List<String> pluginPublisherKeyActionIds() {
        return java.util.List.of(
                PLUGIN_PUBLISHER_KEY_REGISTER,
                PLUGIN_PUBLISHER_KEY_LIST,
                PLUGIN_PUBLISHER_KEY_REVOKE);
    }

    public static java.util.List<String> pluginAdministrationActionIds() {
        return java.util.stream.Stream.of(
                        pluginServiceGrantActionIds().stream(),
                        pluginInstallationReadActionIds().stream(),
                        pluginDocsActionIds().stream(),
                        pluginRuntimeLifecycleActionIds().stream(),
                        pluginInstallationWriteActionIds().stream(),
                        pluginPublisherKeyActionIds().stream())
                .flatMap(java.util.function.Function.identity())
                .toList();
    }

    public static final String ATTR_ACTION_ID = "actionId";
    public static final String ATTR_REQUEST_RELATION_ID = "requestRelationId";

    public static final String ACTOR_HUMAN = "HUMAN";
    public static final String ACTOR_SERVICE = "SERVICE";
    public static final String ACTOR_FRAMEWORK = "FRAMEWORK";

    public static final String AUDIT_ALLOW = "ALLOW";
    public static final String AUDIT_DENY = "DENY";

    public static final String AUDIT_CREATE = "CREATE";
    public static final String AUDIT_UPDATE_VALIDITY = "UPDATE_VALIDITY";
    public static final String AUDIT_SUSPEND = "SUSPEND";
    public static final String AUDIT_ACTIVATE = "ACTIVATE";
    public static final String AUDIT_REVOKE = "REVOKE";
    public static final String AUDIT_EXPIRE = "EXPIRE";

    public static final String UNIQUENESS_GLOBAL = "GLOBAL";
    public static final String UNIQUENESS_PER_SOURCE = "PER_SOURCE";
    public static final String UNIQUENESS_PER_DECLARER = "PER_DECLARER";

    public static final String DECLARER_SOURCE_OWNER = "SOURCE_OWNER";
    public static final String DECLARER_PLATFORM_ONLY = "PLATFORM_ONLY";

    public static final String CARDINALITY_ONE_TO_ONE = "ONE_TO_ONE";
    public static final String CARDINALITY_ONE_TO_MANY = "ONE_TO_MANY";
    public static final String CARDINALITY_MANY_TO_ONE = "MANY_TO_ONE";
    public static final String CARDINALITY_MANY_TO_MANY = "MANY_TO_MANY";

    public static boolean isActionScopedRelation(String relationType) {
        return AUTH_GRANTS_ACTION.equals(relationType)
                || APP_GRANTS_ACTION.equals(relationType)
                || APP_REQUESTS_ACTION.equals(relationType);
    }
}
