package io.framework.api.integration;

import java.util.List;
import java.util.Optional;

/**
 * 集成中心 Connector 类型进程内目录（ADR-0160）。
 *
 * <p>规则：任意已授权插件可在 ACTIVE 生命周期内登记自己的 {@code connectorId}；
 * 插件 stop/禁用时按贡献者注销。一等内置类型（{@code http.rest}/{@code s3.compatible}）
 * 由 Host 在归属插件 ACTIVE 时登记。无需重启 Core。凭证仍只存 SecretRef。
 *
 * <p>服务标识：{@code framework.integration.connector-catalog} / {@code 1.0.0}
 * （内核共享 SPI，可授予任意声明了该服务的插件）。
 */
public interface IntegrationConnectorCatalogAccess {

    record ConnectorType(
        String connectorId,
        String displayName,
        String contributingPluginId
    ) {}

    /**
     * 登记或覆盖同 {@code connectorId}（仅当贡献者相同）；
     * 若已被其他插件占用则拒绝。
     */
    void register(String contributingPluginId, String connectorId, String displayName);

    /** 注销该插件贡献的全部 Connector 类型。 */
    void unregisterByPlugin(String contributingPluginId);

    List<ConnectorType> list();

    Optional<ConnectorType> find(String connectorId);

    boolean isRegistered(String connectorId);
}
