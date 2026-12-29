package io.framework.api.workflow;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 工作流：定义图 + 实例执行账本（ADR-0047/0053/0060/0079/0133/0148/0167）。
 *
 * <p>服务标识：{@code framework.workflow.definition} / {@code 1.0.0}。
 *
 * <p>{@code definitionId}/{@code instanceId}/{@code taskId} 在 APP 内唯一；Gate 必须传 CallerApp owner。
 */
public interface WorkflowDefinitionAccess {
    String SERVICE_ID = "framework.workflow.definition";
    String CONTRACT_VERSION = "1.0.0";

    String DEFAULT_GRAPH_JSON =
            "{\"nodes\":[{\"id\":\"start\",\"type\":\"START\"},{\"id\":\"end\",\"type\":\"END\"}],"
                    + "\"edges\":[{\"from\":\"start\",\"to\":\"end\"}]}";

    record Definition(
            String definitionId,
            String displayName,
            String ownerAppCode,
            String status,
            String graphJson,
            int graphVersion,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record Instance(
            String instanceId,
            String definitionId,
            String ownerAppCode,
            String businessKey,
            String inputJson,
            String status,
            String currentNodeId,
            String contextJson,
            String graphJson,
            Integer graphVersion,
            OffsetDateTime lockedUntil,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record Step(
            String stepId,
            String instanceId,
            String ownerAppCode,
            String nodeId,
            String nodeType,
            String status,
            String detailJson,
            OffsetDateTime createdAt) {}

    record Task(
            String taskId,
            String instanceId,
            String ownerAppCode,
            String nodeId,
            String status,
            String assigneeRef,
            String outputJson,
            OffsetDateTime createdAt,
            OffsetDateTime completedAt) {}

    Definition create(
            String definitionId, String displayName, String graphJson, String ownerAppCode);

    Definition update(
            String definitionId,
            String displayName,
            String graphJson,
            long expectedRevision,
            String ownerAppCode);

    Definition disable(String definitionId, long expectedRevision, String ownerAppCode);

    /**
     * Host-internal enumeration of all ACTIVE definitions（含跨 APP）。 Gate 必须用 {@link
     * #listActive(String)}。
     */
    List<Definition> listActive();

    /** 按归属过滤 ACTIVE definitions；Gate 路径必填 {@code ownerAppCode}。 */
    List<Definition> listActive(String ownerAppCode);

    Optional<Definition> find(String definitionId, String ownerAppCode);

    Optional<Definition> findActive(String definitionId, String ownerAppCode);

    Instance appendAccepted(
            String instanceId,
            String definitionId,
            String ownerAppCode,
            String businessKey,
            String inputJson);

    Optional<Instance> findInstance(String instanceId, String ownerAppCode);

    List<Instance> listAccepted(int limit);

    Optional<Instance> claimRunning(
            String instanceId,
            String ownerAppCode,
            long expectedRevision,
            OffsetDateTime now,
            int leaseSeconds);

    Instance markWaiting(
            String instanceId,
            String ownerAppCode,
            long expectedRevision,
            String currentNodeId,
            String contextJson);

    Instance markCompleted(
            String instanceId, String ownerAppCode, long expectedRevision, String contextJson);

    Instance markFailed(
            String instanceId, String ownerAppCode, long expectedRevision, String detail);

    Instance resumeRunning(
            String instanceId,
            String ownerAppCode,
            long expectedRevision,
            String currentNodeId,
            String contextJson);

    Instance advanceNode(
            String instanceId,
            String ownerAppCode,
            long expectedRevision,
            String currentNodeId,
            String contextJson);

    Step appendStep(
            String stepId,
            String instanceId,
            String ownerAppCode,
            String nodeId,
            String nodeType,
            String status,
            String detailJson);

    List<Step> listSteps(String instanceId, String ownerAppCode, int limit);

    Task appendTask(
            String taskId,
            String instanceId,
            String ownerAppCode,
            String nodeId,
            String assigneeRef);

    Task completeTask(String taskId, String ownerAppCode, String outputJson);

    /** 完成人工任务并继续走图直至下一 WAITING/COMPLETED/FAILED。 */
    Instance completeTaskAndContinue(String taskId, String ownerAppCode, String outputJson);

    /** OPEN → REJECTED；实例标 FAILED（ADR-0148）。 */
    Instance rejectTaskAndFail(String taskId, String ownerAppCode, String reasonJson);

    /** ACCEPTED/RUNNING/WAITING → CANCELLED；打开中的任务标 REJECTED。 */
    Instance cancelInstance(
            String instanceId, String ownerAppCode, long expectedRevision, String reasonJson);

    /** 超时扫描：OPEN 且 createdAt &lt; cutoff 的任务（跨 APP，runner 用）。 */
    List<Task> listOpenTasksCreatedBefore(OffsetDateTime cutoff, int limit);

    Optional<Task> findTask(String taskId, String ownerAppCode);

    Optional<Task> findOpenTask(String instanceId, String nodeId, String ownerAppCode);

    List<Task> listTasks(String instanceId, String ownerAppCode, int limit);
}
