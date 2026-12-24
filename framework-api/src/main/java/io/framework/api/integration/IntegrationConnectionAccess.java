package io.framework.api.integration;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 集成中心一等插件的持久 CONNECTION 目录 + webhook/Sync 受理账本
 * （ADR-0029/0107/0114/0115/0116/0117/0118/0119/0120/0121/0122/0123/0124/0125/0126）。记录仅存不透明 {@code secretRef} 句柄，永不存密钥材料。
 *
 * <p>服务标识：{@code framework.integration.connection} / {@code 1.0.0}。
 */
public interface IntegrationConnectionAccess {

    String WEBHOOK_ACCEPTED = "ACCEPTED";
    String WEBHOOK_COMPLETED = "COMPLETED";
    String WEBHOOK_FAILED = "FAILED";
    String SYNC_ACCEPTED = "ACCEPTED";
    String SYNC_COMPLETED = "COMPLETED";
    String SYNC_FAILED = "FAILED";
    String SYNC_DIRECTION_INBOUND = "INBOUND";
    String SYNC_DIRECTION_OUTBOUND = "OUTBOUND";
    String SYNC_HTTP_GET = "GET";
    String SYNC_HTTP_POST = "POST";
    String SYNC_HTTP_PUT = "PUT";
    String SYNC_HTTP_PATCH = "PATCH";
    String SYNC_HTTP_DELETE = "DELETE";

    record Connection(
        String connectionId,
        String connectorId,
        String displayName,
        String secretRef,
        String ownerAppCode,
        String configJson,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record WebhookEvent(
        String eventId,
        String connectionId,
        String payloadJson,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record SyncJob(
        String jobId,
        String connectionId,
        String direction,
        String resourceType,
        String requestJson,
        String status,
        Integer httpStatus,
        String responseJson,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    /** webhook + INBOUND Sync 同 id 原子写入（ADR-0117）。 */
    record WebhookSyncFanOut(WebhookEvent webhook, SyncJob syncJob) {}

    /** Sync 资源 HTTP 执行模板（ADR-0118/0119/0123）。 */
    record SyncResourceTemplate(
        String connectionId,
        String resourceType,
        String method,
        String path,
        String headersJson,
        String queryJson,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    /** Sync 字段映射（ADR-0120）；spec 含 request/response 规则数组。 */
    record SyncMapping(
        String connectionId,
        String resourceType,
        String specJson,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    Connection create(String connectionId, String connectorId, String displayName,
                      String secretRef, String ownerAppCode, String configJson);

    Connection update(String connectionId, String displayName, String secretRef,
                      String configJson, long expectedRevision);

    /**
     * 软禁用；受 revision 守卫。
     * 若仍有 ACCEPTED webhook / Sync 账本则拒绝（ADR-0124）。
     */
    Connection delete(String connectionId, long expectedRevision);

    /**
     * Host-internal enumeration of all ACTIVE Connections（含跨 APP）。
     * Gate / 业务插件必须用 {@link #listActive(String)} 并传入 CallerApp owner。
     */
    List<Connection> listActive();

    /** 按归属过滤 ACTIVE Connection；Gate 路径必填 {@code ownerAppCode}。 */
    List<Connection> listActive(String ownerAppCode);

    Optional<Connection> findActive(String connectionId);

    /** ACTIVE Connection 且 {@code ownerAppCode} 匹配时返回；否则 empty。 */
    Optional<Connection> findActive(String connectionId, String ownerAppCode);

    /** 连接须 ACTIVE；写入 ACCEPTED，本切片不验签、不投递（ADR-0107）。 */
    WebhookEvent appendAcceptedWebhook(String eventId, String connectionId, String payloadJson);

    /**
     * 连接须 ACTIVE；同一 {@code eventId} 原子写入 webhook ACCEPTED 与 INBOUND Sync ACCEPTED
     *（{@code jobId == eventId}；ADR-0117）。任一侧已存在 → conflict。
     */
    WebhookSyncFanOut appendAcceptedWebhookWithInboundSync(
        String eventId, String connectionId, String payloadJson, String resourceType);

    Optional<WebhookEvent> findWebhook(String eventId);

    /** {@code limit} must be 1–200; no soft default（ADR-0116 hard cut）. */
    List<WebhookEvent> listAcceptedWebhooks(String connectionId, int limit);

    /** Runner 全局 ACCEPTED 轮询；{@code limit} must be 1–500（ADR-0116）。 */
    List<WebhookEvent> listAcceptedWebhooks(int limit);

    /** revision 守卫；仅 ACCEPTED → COMPLETED（ADR-0116）。 */
    WebhookEvent markWebhookCompleted(String eventId, long expectedRevision);

    /** revision 守卫；仅 ACCEPTED → FAILED（ADR-0116）。 */
    WebhookEvent markWebhookFailed(String eventId, long expectedRevision);

    /** 连接须 ACTIVE；写入 ACCEPTED Sync 意图（ADR-0114）。 */
    SyncJob appendAcceptedSyncJob(String jobId, String connectionId, String direction,
                                  String resourceType, String requestJson);

    Optional<SyncJob> findSyncJob(String jobId);

    /** {@code limit} must be 1–200; no soft default. */
    List<SyncJob> listAcceptedSyncJobs(String connectionId, int limit);

    /** Runner 全局 ACCEPTED 轮询；{@code limit} must be 1–500（ADR-0115）。 */
    List<SyncJob> listAcceptedSyncJobs(int limit);

    /** revision 守卫；仅 ACCEPTED → COMPLETED（ADR-0115 LOCAL / INBOUND）。 */
    SyncJob markSyncCompleted(String jobId, long expectedRevision);

    /** revision 守卫；仅 ACCEPTED → FAILED（ADR-0115）。 */
    SyncJob markSyncFailed(String jobId, long expectedRevision);

    /**
     * OUTBOUND execute 落库（ADR-0119）：仅 ACCEPTED → COMPLETED|FAILED，并写入 HTTP 证据。
     * {@code toStatus} must be COMPLETED or FAILED.
     */
    SyncJob finishSyncWithHttp(String jobId, long expectedRevision, String toStatus,
                               int httpStatus, String responseJson);

    /**
     * INBOUND LOCAL 映射完成（ADR-0121）：仅 ACCEPTED → COMPLETED，写入 {@code responseJson}
     *（无 httpStatus）。
     */
    SyncJob finishInboundSyncMapped(String jobId, long expectedRevision, String responseJson);

    /** 连接须 ACTIVE；创建 Sync 资源模板（ADR-0118/0119/0123；headersJson/queryJson 必填对象）。 */
    SyncResourceTemplate createSyncResource(String connectionId, String resourceType,
                                            String method, String path, String headersJson,
                                            String queryJson);

    /** revision 守卫；连接须 ACTIVE。 */
    SyncResourceTemplate updateSyncResource(String connectionId, String resourceType,
                                            String method, String path, String headersJson,
                                            String queryJson, long expectedRevision);

    /** revision 守卫；硬删除。 */
    void deleteSyncResource(String connectionId, String resourceType, long expectedRevision);

    Optional<SyncResourceTemplate> findSyncResource(String connectionId, String resourceType);

    /** {@code limit} must be 1–200; no soft default. */
    List<SyncResourceTemplate> listSyncResources(String connectionId, int limit);

    /** 连接须 ACTIVE；创建 Sync 映射（ADR-0120）。 */
    SyncMapping createSyncMapping(String connectionId, String resourceType, String specJson);

    SyncMapping updateSyncMapping(String connectionId, String resourceType, String specJson,
                                  long expectedRevision);

    void deleteSyncMapping(String connectionId, String resourceType, long expectedRevision);

    Optional<SyncMapping> findSyncMapping(String connectionId, String resourceType);

    /** {@code limit} must be 1–200; no soft default. */
    List<SyncMapping> listSyncMappings(String connectionId, int limit);
}
