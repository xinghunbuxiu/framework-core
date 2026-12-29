package io.framework.core.secret;

import io.framework.api.secret.SecretMaterialAccess;
import io.framework.core.plugin.PluginServiceRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 为 Core 与已授权的一等插件注册进程内密钥材料 SPI。 */
@Component
public class SecretMaterialAccessConfiguration {
    public static final String SERVICE_ID = "framework.secret.material";
    public static final String CONTRACT_VERSION = "1.0.0";

    private final PluginServiceRegistry registry;
    private final SecretMaterialAccess access;

    public SecretMaterialAccessConfiguration(
            PluginServiceRegistry registry, SecretCenterService access) {
        this.registry = registry;
        this.access = access;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        if (!registry.isRegistered(SERVICE_ID, CONTRACT_VERSION))
            registry.register(SERVICE_ID, CONTRACT_VERSION, SecretMaterialAccess.class, access);
    }

    @PreDestroy
    public void unregister() {
        if (registry.isRegistered(SERVICE_ID, CONTRACT_VERSION))
            registry.unregister(SERVICE_ID, CONTRACT_VERSION);
    }
}
