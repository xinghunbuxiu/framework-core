package io.framework.api.ai;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * AI：模型目录 + 调用受理账本 + Provider 完成（ADR-0050/0056/0063/0082/0136）。
 *
 * <p>服务标识：{@code framework.ai.model} / {@code 1.0.0}。
 */
public interface AiModelAccess {

    record Model(
        String modelId,
        String displayName,
        String providerRef,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record Invocation(
        String invocationId,
        String modelId,
        String inputJson,
        String status,
        String outputJson,
        String lastError,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    Model create(String modelId, String displayName, String providerRef);

    Model update(String modelId, String displayName, String providerRef, long expectedRevision);

    Model disable(String modelId, long expectedRevision);

    List<Model> listActive();

    Optional<Model> find(String modelId);

    Optional<Model> findActive(String modelId);

    Invocation appendAccepted(String invocationId, String modelId, String inputJson);

    Optional<Invocation> findInvocation(String invocationId);

    List<Invocation> listAccepted(int limit);

    Invocation markCompleted(String invocationId, long expectedRevision, String outputJson);

    Invocation markFailed(String invocationId, long expectedRevision, String error);
}
