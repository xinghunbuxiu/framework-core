package io.framework.integration.internal;

/** CONNECTION / webhook / Sync 存储的协议稳定状态码。 */
public final class IntegrationConnectionCodes {
    private IntegrationConnectionCodes() {}

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DISABLED = "DISABLED";

    public static final String WEBHOOK_ACCEPTED = "ACCEPTED";
    public static final String WEBHOOK_COMPLETED = "COMPLETED";
    public static final String WEBHOOK_FAILED = "FAILED";
    public static final String SYNC_ACCEPTED = "ACCEPTED";
    public static final String SYNC_COMPLETED = "COMPLETED";
    public static final String SYNC_FAILED = "FAILED";
    public static final String SYNC_DIRECTION_INBOUND = "INBOUND";
    public static final String SYNC_DIRECTION_OUTBOUND = "OUTBOUND";
    public static final String SYNC_HTTP_GET = "GET";
    public static final String SYNC_HTTP_POST = "POST";
    public static final String SYNC_HTTP_PUT = "PUT";
    public static final String SYNC_HTTP_PATCH = "PATCH";
    public static final String SYNC_HTTP_DELETE = "DELETE";
}
