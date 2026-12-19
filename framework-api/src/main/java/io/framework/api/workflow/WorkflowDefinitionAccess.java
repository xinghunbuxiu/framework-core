package io.framework.api.workflow;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 工作流：定义目录 + 启动受理账本 + LOCAL 完成（ADR-0047/0053/0060/0079）。
 *
 * <p>服务标识：{@code framework.workflow.definition} / {@code 1.0.0}。
 */
public interface WorkflowDefinitionAccess {

    record Definition(
        String definitionId,
        String displayName,
        String status,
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
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    Definition create(String definitionId, String displayName);

    Definition update(String definitionId, String displayName, long expectedRevision);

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

    Instance markCompleted(String instanceId, long expectedRevision);

    Instance markFailed(String instanceId, long expectedRevision);
}
