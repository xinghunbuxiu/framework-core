package io.framework.event.internal;

import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** consumerRef 方案解析（ADR-0068/0070）。{@code gate:} 由投递 runner 进程内唤起 Gate。 */
public final class EventConsumerRef {
    public enum Scheme {
        OPAQUE("opaque"),
        NOOP("noop"),
        LOG("log"),
        GATE("gate");

        private static final Map<String, Scheme> BY_WIRE_VALUE =
                java.util.Arrays.stream(values())
                        .collect(
                                Collectors.toUnmodifiableMap(
                                        scheme -> scheme.wireValue, Function.identity()));

        private final String wireValue;

        Scheme(String wireValue) {
            this.wireValue = wireValue;
        }

        private static Scheme fromWireValue(String value) {
            return BY_WIRE_VALUE.getOrDefault(value, OPAQUE);
        }
    }

    private EventConsumerRef() {}

    public static Scheme schemeOf(String consumerRef) {
        if (consumerRef == null || consumerRef.isBlank()) return Scheme.OPAQUE;
        int colon = consumerRef.indexOf(':');
        if (colon <= 0) return Scheme.OPAQUE;
        String scheme = consumerRef.substring(0, colon).trim().toLowerCase(Locale.ROOT);
        return Scheme.fromWireValue(scheme);
    }

    public static String remainder(String consumerRef) {
        if (consumerRef == null) return "";
        int colon = consumerRef.indexOf(':');
        if (colon < 0 || colon >= consumerRef.length() - 1) return consumerRef.trim();
        return consumerRef.substring(colon + 1).trim();
    }
}
