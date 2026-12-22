package io.framework.api.device;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 设备登记目录 + opaque scope USES + 心跳 + 指令受理/投递 + 关系物化（ADR-0101/0102/0103/0104/0105/0137）。
 *
 * <p>服务标识：{@code framework.device.registry} / {@code 1.0.0}。
 */
public interface DeviceAccess {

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
        OffsetDateTime updatedAt
    ) {}

    record ScopeBinding(
        String scopeRef,
        String deviceId,
        String sourceNodeId,
        String targetNodeId,
        String relationId,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    Device create(
        String deviceId,
        String displayName,
        String deviceKind,
        String externalRef,
        String credentialSecretRef,
        String ownerAppCode
    );

    Device update(
        String deviceId,
        String displayName,
        String externalRef,
        String credentialSecretRef,
        long expectedRevision
    );

    Device disable(String deviceId, long expectedRevision);

    Device bindFrameworkNode(String deviceId, String frameworkNodeId, long expectedRevision);

    Device clearFrameworkNode(String deviceId, long expectedRevision);

    List<Device> listActive(String deviceKind);

    Optional<Device> find(String deviceId);

    Optional<Device> findActive(String deviceId);

    /** {@code sourceNodeId} 可空；若设备已 bind-node 且传入 source，则投影并按 ADR-0104 自动物化。 */
    ScopeBinding bindScope(String scopeRef, String deviceId, String sourceNodeId);

    ScopeBinding unbindScope(String scopeRef, String deviceId, long expectedRevision);

    /**
     * 写入投影后按 ADR-0104 自动物化 Core {@code fw_node_relation}。
     */
    ScopeBinding reifyScope(String scopeRef, String deviceId, String sourceNodeId, long expectedRevision);

    /**
     * 将已投影的 ACTIVE USES 镜像写入 Core {@code fw_node_relation}（ADR-0105；修复/重物化）。
     */
    ScopeBinding materializeRelation(String scopeRef, String deviceId, long expectedRevision);

    List<ScopeBinding> listActiveBindingsByScope(String scopeRef);

    /**
     * 上报心跳 / 在线态（ADR-0102）。不递增 revision；设备须 ACTIVE。
     *
     * @param presence 可空，默认 {@link #PRESENCE_ONLINE}
     * @param seenAt 可空，默认服务端当前时间
     */
    Device recordHeartbeat(String deviceId, String presence, OffsetDateTime seenAt);

    record Command(
        String commandId,
        String deviceId,
        String commandType,
        String payloadJson,
        String resultJson,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    /** 设备须 ACTIVE；写入 ACCEPTED，不执行外设（ADR-0103）。 */
    Command appendAcceptedCommand(
        String commandId,
        String deviceId,
        String commandType,
        String payloadJson
    );

    Optional<Command> findCommand(String commandId);

    List<Command> listAcceptedCommands(String deviceId, int limit);

    /** Host runner poll：全局 ACCEPTED 队列（ADR-0137）。 */
    List<Command> listAcceptedCommands(int limit);

    /** Host runner：ACCEPTED → DISPATCHED（ADR-0156）。 */
    Command markCommandDispatched(String commandId, long expectedRevision);

    /**
     * Host runner：DISPATCHED 且 {@code updated_at} 早于截止时间的陈旧命令（ADR-0156）。
     */
    List<Command> listDispatchedOlderThan(OffsetDateTime updatedBefore, int limit);

    Command markCommandCompleted(String commandId, long expectedRevision, String resultJson);

    Command markCommandFailed(String commandId, long expectedRevision, String resultJson);
}
