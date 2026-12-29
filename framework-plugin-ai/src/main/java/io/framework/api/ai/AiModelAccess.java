package io.framework.api.ai;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * AI：模型目录 + 调用受理账本 + Provider 完成（ADR-0050/0056/0063/0082/0136/0167）。
 *
 * <p>服务标识：{@code framework.ai.model} / {@code 1.0.0}。
 *
 * <p>{@code modelId}/{@code invocationId} 在 APP 内唯一；Gate 必须传 CallerApp owner。
 */
public interface AiModelAccess {
    String SERVICE_ID = "framework.ai.model";
    String CONTRACT_VERSION = "1.0.0";

    record Model(
            String modelId,
            String displayName,
            String providerRef,
            String ownerAppCode,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record Invocation(
            String invocationId,
            String modelId,
            String ownerAppCode,
            String inputJson,
            String status,
            String outputJson,
            String lastError,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    Model create(String modelId, String displayName, String providerRef, String ownerAppCode);

    Model update(
            String modelId,
            String displayName,
            String providerRef,
            long expectedRevision,
            String ownerAppCode);

    Model disable(String modelId, long expectedRevision, String ownerAppCode);

    /**
     * Host-internal enumeration of all ACTIVE models（含跨 APP）。 Gate 必须用 {@link #listActive(String)}。
     */
    List<Model> listActive();

    /** 按归属过滤 ACTIVE models；Gate 路径必填 {@code ownerAppCode}。 */
    List<Model> listActive(String ownerAppCode);

    Optional<Model> find(String modelId, String ownerAppCode);

    Optional<Model> findActive(String modelId, String ownerAppCode);

    Invocation appendAccepted(
            String invocationId, String modelId, String ownerAppCode, String inputJson);

    Optional<Invocation> findInvocation(String invocationId, String ownerAppCode);

    List<Invocation> listAccepted(int limit);

    Invocation markCompleted(
            String invocationId, String ownerAppCode, long expectedRevision, String outputJson);

    Invocation markFailed(
            String invocationId, String ownerAppCode, long expectedRevision, String error);
}
