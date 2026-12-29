package io.framework.core.observability;

/** Stable event_type codes written by Framework runtime diagnostics. */
public enum RuntimeEventType {
    GATE_INVOCATION,
    SECURITY_DECISION,
    AUTH_LIFECYCLE;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
