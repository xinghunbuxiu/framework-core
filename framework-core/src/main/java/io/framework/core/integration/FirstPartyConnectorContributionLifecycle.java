package io.framework.core.integration;

import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 一等插件 ACTIVE 时向 Connector 目录贡献内置类型（ADR-0160）。
 *
 * <p>登记发生在 Host 侧（与 exclusive store SPI 同生命周期），避免插件
 * {@code start()} 在 durable grant 之前访问共享 SPI 导致安装失败。
 * 第三方插件仍经已授权的 {@code framework.integration.connector-catalog} 在
 * {@code start}/{@code stop} 热登记。
 */
@Component
public class FirstPartyConnectorContributionLifecycle {
    public static final String INTEGRATION_PLUGIN_ID = "io.framework.integration";
    public static final String STORAGE_PLUGIN_ID = "io.framework.storage";
    public static final String CONNECTOR_HTTP_REST = "http.rest";
    public static final String CONNECTOR_S3_COMPATIBLE = "s3.compatible";

    private final IntegrationConnectorCatalogService catalog;

    public FirstPartyConnectorContributionLifecycle(IntegrationConnectorCatalogService catalog) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
    }

    public void registerForOwner(String pluginId) {
        if (INTEGRATION_PLUGIN_ID.equals(pluginId)) {
            catalog.register(INTEGRATION_PLUGIN_ID, CONNECTOR_HTTP_REST, "HTTP REST");
            return;
        }
        if (STORAGE_PLUGIN_ID.equals(pluginId)) {
            catalog.register(STORAGE_PLUGIN_ID, CONNECTOR_S3_COMPATIBLE, "S3 Compatible Object Storage");
        }
    }

    public void unregisterForOwner(String pluginId) {
        if (INTEGRATION_PLUGIN_ID.equals(pluginId) || STORAGE_PLUGIN_ID.equals(pluginId))
            catalog.unregisterByPlugin(pluginId);
    }
}
