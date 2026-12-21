package io.framework.core.event;

/**
 * consumerRef 方案解析（ADR-0068/0070）。{@code gate:} 由投递 runner 进程内唤起 Gate。
 */
public final class EventConsumerRef {
    public enum Scheme {
        OPAQUE,
        NOOP,
        LOG,
        GATE
    }

    private EventConsumerRef() {}

    public static Scheme schemeOf(String consumerRef) {
        if (consumerRef == null || consumerRef.isBlank())
            return Scheme.OPAQUE;
        int colon = consumerRef.indexOf(':');
        if (colon <= 0)
            return Scheme.OPAQUE;
        String scheme = consumerRef.substring(0, colon).trim().toLowerCase();
        return switch (scheme) {
            case "noop" -> Scheme.NOOP;
            case "log" -> Scheme.LOG;
            case "gate" -> Scheme.GATE;
            default -> Scheme.OPAQUE;
        };
    }

    public static String remainder(String consumerRef) {
        if (consumerRef == null)
            return "";
        int colon = consumerRef.indexOf(':');
        if (colon < 0 || colon >= consumerRef.length() - 1)
            return consumerRef.trim();
        return consumerRef.substring(colon + 1).trim();
    }
}
