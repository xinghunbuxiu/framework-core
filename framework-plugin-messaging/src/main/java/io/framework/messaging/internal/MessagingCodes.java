package io.framework.messaging.internal;

public final class MessagingCodes {
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DISABLED = "DISABLED";

    public static final String MESSAGE_ACCEPTED = "ACCEPTED";
    public static final String MESSAGE_SENDING = "SENDING";
    public static final String MESSAGE_SENT = "SENT";
    public static final String MESSAGE_DELIVERED = "DELIVERED";
    public static final String MESSAGE_FAILED = "FAILED";
    public static final String MESSAGE_UNKNOWN = "UNKNOWN";

    public static final String RECEIPT_SENT = "SENT";
    public static final String RECEIPT_DELIVERED = "DELIVERED";
    public static final String RECEIPT_FAILED = "FAILED";
    public static final String RECEIPT_UNKNOWN = "UNKNOWN";
    public static final String RECEIPT_BOUNCED = "BOUNCED";

    public static final String PROVIDER_IN_APP = "in_app";
    public static final String PROVIDER_NONE = "none";

    private MessagingCodes() {}
}
