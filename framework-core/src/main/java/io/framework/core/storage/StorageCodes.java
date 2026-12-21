package io.framework.core.storage;

public final class StorageCodes {
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DISABLED = "DISABLED";
    public static final String TYPE_LOCAL = "LOCAL";
    public static final String TYPE_S3 = "S3";
    public static final String DEFAULT_LOCAL_PROVIDER_ID = "storage.local.default";
    /** Gate put 首片上限（字节）。 */
    public static final int MAX_PUT_BYTES = 2 * 1024 * 1024;
    public static final int DEFAULT_PRESIGN_SECONDS = 900;
    public static final int MAX_PRESIGN_SECONDS = 3600;

    private StorageCodes() {}
}
