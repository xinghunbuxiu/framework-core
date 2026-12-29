package io.framework.workflow.internal;

public final class WorkflowCodes {
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DISABLED = "DISABLED";

    public static final String INSTANCE_ACCEPTED = "ACCEPTED";
    public static final String INSTANCE_RUNNING = "RUNNING";
    public static final String INSTANCE_WAITING = "WAITING";
    public static final String INSTANCE_COMPLETED = "COMPLETED";
    public static final String INSTANCE_FAILED = "FAILED";

    /** 人工取消（ADR-0148）。 */
    public static final String INSTANCE_CANCELLED = "CANCELLED";

    public static final String STEP_OK = "OK";
    public static final String STEP_FAILED = "FAILED";
    public static final String STEP_WAITING = "WAITING";

    public static final String TASK_OPEN = "OPEN";
    public static final String TASK_COMPLETED = "COMPLETED";
    public static final String TASK_REJECTED = "REJECTED";

    public static final String NODE_START = "START";
    public static final String NODE_END = "END";
    public static final String NODE_PASS = "PASS";
    public static final String NODE_HUMAN = "HUMAN";
    public static final String NODE_XOR = "XOR";

    /** 受理 Messaging 消息（ADR-0145）；actionId=channelId，assigneeRef=recipientRef。 */
    public static final String NODE_MESSAGE = "MESSAGE";

    private WorkflowCodes() {}
}
