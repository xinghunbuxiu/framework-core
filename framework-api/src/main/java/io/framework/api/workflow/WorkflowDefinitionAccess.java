package io.framework.api.workflow;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 工作流：定义图 + 实例执行账本（ADR-0047/0053/0060/0079/0133）。
 *
 * <p>服务标识：{@code framework.workflow.definition} / {@code 1.0.0}。
 */
public interface WorkflowDefinitionAccess {

    String DEFAULT_GRAPH_JSON =
        "{\"nodes\":[{\"id\":\"start\",\"type\":\"START\"},{\"id\":\"end\",\"type\":\"END\"}],"
            + "\"edges\":[{\"from\":\"start\",\"to\":\"end\"}]}";

    record Definition(
        String definitionId,
        String displayName,
        String status,
        String graphJson,
        int graphVersion,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record Instance(
        String instanceId,
        String definitionId,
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
        OffsetDateTime updatedAt
    ) {}

    record Step(
        String stepId,
        String instanceId,
        String nodeId,
        String nodeType,
        String status,
        String detailJson,
        OffsetDateTime createdAt
    ) {}

    record Task(
        String taskId,
        String instanceId,
        String nodeId,
        String status,
        String assigneeRef,
        String outputJson,
        OffsetDateTime createdAt,
        OffsetDateTime completedAt
    ) {}

    Definition create(String definitionId, String displayName, String graphJson);

    Definition update(
        String definitionId,
        String displayName,
        String graphJson,
        long expectedRevision
    );

    Definition disable(String definitionId, long expectedRevision);

    List<Definition> listActive();

    Optional<Definition> find(String definitionId);

    Optional<Definition> findActive(String definitionId);

    Instance appendAccepted(
        String instanceId,
        String definitionId,
        String businessKey,
        String inputJson
    );

    Optional<Instance> findInstance(String instanceId);

    List<Instance> listAccepted(int limit);

    Optional<Instance> claimRunning(
        String instanceId,
        long expectedRevision,
        OffsetDateTime now,
        int leaseSeconds
    );

    Instance markWaiting(String instanceId, long expectedRevision, String currentNodeId, String contextJson);

    Instance markCompleted(String instanceId, long expectedRevision, String contextJson);

    Instance markFailed(String instanceId, long expectedRevision, String detail);

    Instance resumeRunning(
        String instanceId,
        long expectedRevision,
        String currentNodeId,
        String contextJson
    );

    Instance advanceNode(
        String instanceId,
        long expectedRevision,
        String currentNodeId,
        String contextJson
    );

    Step appendStep(
        String stepId,
        String instanceId,
        String nodeId,
        String nodeType,
        String status,
        String detailJson
    );

    List<Step> listSteps(String instanceId, int limit);

    Task appendTask(
        String taskId,
        String instanceId,
        String nodeId,
        String assigneeRef
    );

    Task completeTask(String taskId, String outputJson);

    /**
     * 完成人工任务并继续走图直至下一 WAITING/COMPLETED/FAILED。
     */
    Instance completeTaskAndContinue(String taskId, String outputJson);

    Optional<Task> findTask(String taskId);

    Optional<Task> findOpenTask(String instanceId, String nodeId);

    List<Task> listTasks(String instanceId, int limit);
}
