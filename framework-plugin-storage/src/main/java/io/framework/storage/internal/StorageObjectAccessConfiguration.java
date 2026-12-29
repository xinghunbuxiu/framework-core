package io.framework.storage.internal;

import io.framework.api.plugin.PluginServiceExport;
import io.framework.api.storage.StorageObjectAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** storage owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class StorageObjectAccessConfiguration {
    public static final String SERVICE_ID = StorageObjectAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = StorageObjectAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<StorageObjectAccess> storageHostService(
            StorageObjectService implementation) {
        return new PluginServiceExport<>(
                "io.framework.storage",
                SERVICE_ID,
                CONTRACT_VERSION,
                StorageObjectAccess.class,
                implementation);
    }
}
