package io.framework.core.integration;

/**
 * 集成 CONNECTION Host store SPI 标识。
 * 实际注册由 {@link io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle}
 * 在归属插件 ACTIVE 时完成。
 */
public final class IntegrationConnectionAccessConfiguration {
    public static final String SERVICE_ID = "framework.integration.connection";
    public static final String CONTRACT_VERSION = "1.0.0";

    private IntegrationConnectionAccessConfiguration() {}
}
