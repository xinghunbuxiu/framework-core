package io.framework.event.internal;

import io.framework.api.event.EventOutboxAccess;
import io.framework.api.plugin.PluginServiceExport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** event owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class EventOutboxAccessConfiguration {
    public static final String SERVICE_ID = EventOutboxAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = EventOutboxAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<EventOutboxAccess> eventHostService(EventOutboxService implementation) {
        return new PluginServiceExport<>(
                "io.framework.event",
                SERVICE_ID,
                CONTRACT_VERSION,
                EventOutboxAccess.class,
                implementation);
    }
}
