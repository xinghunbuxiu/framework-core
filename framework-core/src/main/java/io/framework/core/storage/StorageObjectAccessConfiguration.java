package io.framework.core.storage;

/** 对象存储 Host store SPI 标识（ACTIVE 时由 ExclusiveHostStoreSpiLifecycle 注册）。 */
public final class StorageObjectAccessConfiguration {
    public static final String SERVICE_ID = "framework.storage.object";
    public static final String CONTRACT_VERSION = "1.0.0";

    private StorageObjectAccessConfiguration() {}
}
