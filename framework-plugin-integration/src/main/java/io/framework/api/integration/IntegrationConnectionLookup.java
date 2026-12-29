package io.framework.api.integration;

import java.util.Optional;

/**
 * 内核共享、只读的 Connection 查询（ADR-0160）。
 *
 * <p>供非 Integration 归属插件（如 Storage）在已授权后解析 {@code connectionId}→ {@code secretRef}/{@code
 * configJson}，而不授予独占的 {@code framework.integration.connection} 写库 SPI。
 *
 * <p>服务标识：{@code framework.integration.connection-lookup} / {@code 1.0.0}
 */
public interface IntegrationConnectionLookup {

    /** ACTIVE Connection 快照；不含密钥材料（仅 opaque {@code secretRef}）。 */
    record ConnectionSnapshot(
            String connectionId,
            String connectorId,
            String displayName,
            String secretRef,
            String ownerAppCode,
            String configJson,
            String status) {}

    /**
     * Host-internal id-only lookup. Ambiguous when multiple Apps share {@code connectionId}
     * (ADR-0164); prefer {@link #findActive(String, String)}.
     */
    Optional<ConnectionSnapshot> findActive(String connectionId);

    /** ACTIVE Connection 且 {@code ownerAppCode} 匹配；否则 empty。 */
    Optional<ConnectionSnapshot> findActive(String connectionId, String ownerAppCode);
}
