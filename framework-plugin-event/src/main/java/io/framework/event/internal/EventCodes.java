package io.framework.event.internal;

public final class EventCodes {
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_DELIVERED = "DELIVERED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_CLAIMED = "CLAIMED";

    public static final String SUBSCRIPTION_ACTIVE = "ACTIVE";
    public static final String SUBSCRIPTION_DISABLED = "DISABLED";
    public static final String TYPE_ACTIVE = "ACTIVE";
    public static final String TYPE_DISABLED = "DISABLED";

    private EventCodes() {}
}
