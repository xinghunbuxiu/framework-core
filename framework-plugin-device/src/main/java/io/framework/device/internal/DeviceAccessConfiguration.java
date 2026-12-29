package io.framework.device.internal;

import io.framework.api.device.DeviceAccess;
import io.framework.api.plugin.PluginServiceExport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** device owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class DeviceAccessConfiguration {
    public static final String SERVICE_ID = DeviceAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = DeviceAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<DeviceAccess> deviceHostService(DeviceRegistryService implementation) {
        return new PluginServiceExport<>(
                "io.framework.device",
                SERVICE_ID,
                CONTRACT_VERSION,
                DeviceAccess.class,
                implementation);
    }
}
