package io.framework.api.security;

import java.util.UUID;

/**
 * Diagnostics accept identifiers and fixed reason codes, never credentials or exception messages.
 */
public interface AuthenticationEvents {
    void recordAuthEvent(
            UUID correlationId,
            String component,
            String operation,
            Outcome outcome,
            String reasonCode,
            UUID humanNodeId,
            UUID serviceIdentityNodeId,
            Integer httpStatus);

    enum Outcome {
        STARTED,
        SUCCEEDED,
        REJECTED,
        FAILED,
        OBSERVED;

        public boolean matches(String raw) {
            return name().equals(raw);
        }

        public static boolean isKnown(String raw) {
            for (Outcome outcome : values()) if (outcome.matches(raw)) return true;
            return false;
        }
    }
}
