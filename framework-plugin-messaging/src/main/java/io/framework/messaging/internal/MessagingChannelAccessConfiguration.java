package io.framework.messaging.internal;

import io.framework.api.messaging.MessagingChannelAccess;
import io.framework.api.plugin.PluginServiceExport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** messaging owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class MessagingChannelAccessConfiguration {
    public static final String SERVICE_ID = MessagingChannelAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = MessagingChannelAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<MessagingChannelAccess> messagingHostService(
            MessagingChannelService implementation) {
        return new PluginServiceExport<>(
                "io.framework.messaging",
                SERVICE_ID,
                CONTRACT_VERSION,
                MessagingChannelAccess.class,
                implementation);
    }
}
