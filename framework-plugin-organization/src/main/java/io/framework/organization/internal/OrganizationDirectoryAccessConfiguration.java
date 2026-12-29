package io.framework.organization.internal;

import io.framework.api.organization.OrganizationDirectoryAccess;
import io.framework.api.plugin.PluginServiceExport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** organization owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class OrganizationDirectoryAccessConfiguration {
    public static final String SERVICE_ID = OrganizationDirectoryAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = OrganizationDirectoryAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<OrganizationDirectoryAccess> organizationHostService(
            OrganizationDirectoryService implementation) {
        return new PluginServiceExport<>(
                "io.framework.organization",
                SERVICE_ID,
                CONTRACT_VERSION,
                OrganizationDirectoryAccess.class,
                implementation);
    }
}
