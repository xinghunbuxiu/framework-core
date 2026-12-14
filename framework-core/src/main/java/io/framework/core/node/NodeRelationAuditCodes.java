package io.framework.core.node;

/**
 * Protocol-stable codes for fw_node_relation_audit_event actor_kind / operation / decision
 * (aligned with Flyway CHECKs).
 */
public final class NodeRelationAuditCodes {
    private NodeRelationAuditCodes() {}

    public static final String ACTOR_HUMAN = "HUMAN";
    public static final String ACTOR_SERVICE = "SERVICE";
    public static final String ACTOR_FRAMEWORK = "FRAMEWORK";

    public static final String OP_CREATE = "CREATE";
    public static final String OP_UPDATE_VALIDITY = "UPDATE_VALIDITY";
    public static final String OP_SUSPEND = "SUSPEND";
    public static final String OP_ACTIVATE = "ACTIVATE";
    public static final String OP_REVOKE = "REVOKE";
    public static final String OP_EXPIRE = "EXPIRE";

    public static final String DECISION_ALLOW = "ALLOW";
    public static final String DECISION_DENY = "DENY";
}
