package io.framework.core.messaging;

/**
 * 消息通道 Host store SPI 标识。
 * 实际注册由 {@link io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle}
 * 在归属插件 ACTIVE 时完成。
 */
public final class MessagingChannelAccessConfiguration {
    public static final String SERVICE_ID = "framework.messaging.channel";
    public static final String CONTRACT_VERSION = "1.0.0";

    private MessagingChannelAccessConfiguration() {}
}
