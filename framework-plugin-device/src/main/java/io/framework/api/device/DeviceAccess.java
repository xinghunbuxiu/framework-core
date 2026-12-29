package io.framework.api.device;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 设备登记目录 + opaque scope USES + 心跳 + 指令受理/投递 + 关系物化 （ADR-0101/0102/0103/0104/0105/0137/0166）。
 *
 * <p>{@code deviceId} / {@code commandId} 均为 APP 内唯一（PK 含 {@code ownerAppCode}）； 错主与不存在不可区分。
 *
 * <p>服务标识：{@code framework.device.registry} / {@code 1.0.0}。
 */
public interface DeviceAccess {
    String SERVICE_ID = "framework.device.registry";
    String CONTRACT_VERSION = "1.0.0";

    String KIND_TERMINAL = "TERMINAL";
    String KIND_PRINTER = "PRINTER";
    String KIND_SCANNER = "SCANNER";
    String KIND_GATEWAY = "GATEWAY";
    String KIND_OTHER = "OTHER";

    String STATUS_ACTIVE = "ACTIVE";
    String STATUS_DISABLED = "DISABLED";

    String PRESENCE_UNKNOWN = "UNKNOWN";
    String PRESENCE_ONLINE = "ONLINE";
    String PRESENCE_OFFLINE = "OFFLINE";

    String COMMAND_ACCEPTED = "ACCEPTED";
    String COMMAND_DISPATCHED = "DISPATCHED";
    String COMMAND_COMPLETED = "COMPLETED";
    String COMMAND_FAILED = "FAILED";

    record Device(
            String deviceId,
            String displayName,
            String deviceKind,
            String externalRef,
            String credentialSecretRef,
            String ownerAppCode,
            String frameworkNodeId,
            String status,
            String presence,
            OffsetDateTime lastSeenAt,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record ScopeBinding(
            String scopeRef,
            String deviceId,
            String ownerAppCode,
            String sourceNodeId,
            String targetNodeId,
            String relationId,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    Device create(
            String deviceId,
            String displayName,
            String deviceKind,
            String externalRef,
            String credentialSecretRef,
            String ownerAppCode);

    Device update(
            String deviceId,
            String displayName,
            String externalRef,
            String credentialSecretRef,
            long expectedRevision,
            String ownerAppCode);

    Device disable(String deviceId, long expectedRevision, String ownerAppCode);

    Device bindFrameworkNode(
            String deviceId, String frameworkNodeId, long expectedRevision, String ownerAppCode);

    Device clearFrameworkNode(String deviceId, long expectedRevision, String ownerAppCode);

    /** Host-internal enumeration；{@code ownerAppCode} 可空表示不过滤归属。 Gate 必须传入 CallerApp owner。 */
    List<Device> listActive(String deviceKind, String ownerAppCode);

    /**
     * Host-internal id-only lookup. Ambiguous when multiple Apps share {@code deviceId} (ADR-0166);
     * returns only when exactly one ACTIVE match exists.
     */
    Optional<Device> findActive(String deviceId);

    Optional<Device> findActive(String deviceId, String ownerAppCode);

    Optional<Device> find(String deviceId, String ownerAppCode);

    ScopeBinding bindScope(
            String scopeRef, String deviceId, String ownerAppCode, String sourceNodeId);

    ScopeBinding unbindScope(
            String scopeRef, String deviceId, String ownerAppCode, long expectedRevision);

    ScopeBinding reifyScope(
            String scopeRef,
            String deviceId,
            String ownerAppCode,
            String sourceNodeId,
            long expectedRevision);

    ScopeBinding materializeRelation(
            String scopeRef, String deviceId, String ownerAppCode, long expectedRevision);

    List<ScopeBinding> listActiveBindingsByScope(String scopeRef);

    Device recordHeartbeat(
            String deviceId, String ownerAppCode, String presence, OffsetDateTime seenAt);

    record Command(
            String commandId,
            String deviceId,
            String ownerAppCode,
            String commandType,
            String payloadJson,
            String resultJson,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    Command appendAcceptedCommand(
            String commandId,
            String deviceId,
            String ownerAppCode,
            String commandType,
            String payloadJson);

    Optional<Command> findCommand(String commandId, String ownerAppCode);

    List<Command> listAcceptedCommands(String deviceId, String ownerAppCode, int limit);

    /** Host runner poll：全局 ACCEPTED 队列（ADR-0137）。 */
    List<Command> listAcceptedCommands(int limit);

    Command markCommandDispatched(String commandId, String ownerAppCode, long expectedRevision);

    List<Command> listDispatchedOlderThan(OffsetDateTime updatedBefore, int limit);

    Command markCommandCompleted(
            String commandId, String ownerAppCode, long expectedRevision, String resultJson);

    Command markCommandFailed(
            String commandId, String ownerAppCode, long expectedRevision, String resultJson);
}
