package io.framework.core.integration;

import io.framework.api.integration.IntegrationConnectionLookup;
import io.framework.core.plugin.PluginServiceRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 内核共享 Connection 只读查询 SPI（ADR-0160）。
 */
@Component
public class IntegrationConnectionLookupAccessConfiguration {
    public static final String SERVICE_ID = "framework.integration.connection-lookup";
    public static final String CONTRACT_VERSION = "1.0.0";

    private final PluginServiceRegistry registry;
    private final IntegrationConnectionLookup access;

    public IntegrationConnectionLookupAccessConfiguration(
        PluginServiceRegistry registry,
        IntegrationConnectionLookupService access
    ) {
        this.registry = registry;
        this.access = access;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        if (!registry.isRegistered(SERVICE_ID, CONTRACT_VERSION))
            registry.register(SERVICE_ID, CONTRACT_VERSION, IntegrationConnectionLookup.class, access);
    }

    @PreDestroy
    public void unregister() {
        if (registry.isRegistered(SERVICE_ID, CONTRACT_VERSION))
            registry.unregister(SERVICE_ID, CONTRACT_VERSION);
    }
}
