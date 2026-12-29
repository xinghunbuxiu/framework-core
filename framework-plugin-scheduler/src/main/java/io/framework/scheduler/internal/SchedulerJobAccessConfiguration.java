package io.framework.scheduler.internal;

import io.framework.api.plugin.PluginServiceExport;
import io.framework.api.scheduler.SchedulerJobAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** scheduler owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class SchedulerJobAccessConfiguration {
    public static final String SERVICE_ID = SchedulerJobAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = SchedulerJobAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<SchedulerJobAccess> schedulerHostService(
            SchedulerJobService implementation) {
        return new PluginServiceExport<>(
                "io.framework.scheduler",
                SERVICE_ID,
                CONTRACT_VERSION,
                SchedulerJobAccess.class,
                implementation);
    }
}
