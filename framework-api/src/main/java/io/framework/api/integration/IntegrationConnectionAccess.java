package io.framework.api.integration;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 集成中心一等插件的持久 CONNECTION 目录。
 * 记录仅存不透明 {@code secretRef} 句柄，永不存密钥材料。
 *
 * <p>服务标识：{@code framework.integration.connection} / {@code 1.0.0}。
 */
public interface IntegrationConnectionAccess {

    record Connection(
        String connectionId,
        String connectorId,
        String displayName,
        String secretRef,
        String ownerAppCode,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    Connection create(String connectionId, String connectorId, String displayName,
                      String secretRef, String ownerAppCode);

    Connection update(String connectionId, String displayName, String secretRef,
                      long expectedRevision);

    /** 软禁用；受 revision 守卫。 */
    Connection delete(String connectionId, long expectedRevision);

    List<Connection> listActive();

    Optional<Connection> findActive(String connectionId);
}
