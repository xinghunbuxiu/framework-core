package io.framework.core.device;

/**
 * 设备登记 Host store SPI 标识。
 * 实际注册由 {@link io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle}
 * 在归属插件 ACTIVE 时完成。
 */
public final class DeviceAccessConfiguration {
    public static final String SERVICE_ID = "framework.device.registry";
    public static final String CONTRACT_VERSION = "1.0.0";

    private DeviceAccessConfiguration() {}
}
