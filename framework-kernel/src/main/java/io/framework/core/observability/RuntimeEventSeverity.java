package io.framework.core.observability;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** Stable severity codes persisted on fw_runtime_event. */
public enum RuntimeEventSeverity {
    TRACE,
    DEBUG,
    INFO,
    WARN,
    ERROR;

    private static final Set<String> CODES =
            Arrays.stream(values())
                    .map(RuntimeEventSeverity::code)
                    .collect(Collectors.toUnmodifiableSet());

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }

    public static boolean isKnown(String raw) {
        return raw != null && CODES.contains(raw);
    }
}
