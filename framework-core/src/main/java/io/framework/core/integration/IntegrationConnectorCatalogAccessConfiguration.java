package io.framework.core.integration;

import io.framework.api.integration.IntegrationConnectorCatalogAccess;
import io.framework.core.plugin.PluginServiceRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 内核共享 Connector 目录 SPI：Core 启动即注册，插件 ACTIVE 时热贡献类型（ADR-0160）。
 */
@Component
public class IntegrationConnectorCatalogAccessConfiguration {
    public static final String SERVICE_ID = "framework.integration.connector-catalog";
    public static final String CONTRACT_VERSION = "1.0.0";

    private final PluginServiceRegistry registry;
    private final IntegrationConnectorCatalogAccess access;

    public IntegrationConnectorCatalogAccessConfiguration(
        PluginServiceRegistry registry,
        IntegrationConnectorCatalogService access
    ) {
        this.registry = registry;
        this.access = access;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        if (!registry.isRegistered(SERVICE_ID, CONTRACT_VERSION))
            registry.register(SERVICE_ID, CONTRACT_VERSION, IntegrationConnectorCatalogAccess.class, access);
    }

    @PreDestroy
    public void unregister() {
        if (registry.isRegistered(SERVICE_ID, CONTRACT_VERSION))
            registry.unregister(SERVICE_ID, CONTRACT_VERSION);
    }
}
