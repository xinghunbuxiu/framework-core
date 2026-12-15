package io.framework.core.node;

/** Persistent one-shot state for operator-controlled platform bootstrap operations. */
public final class PlatformBootstrapState {
    public static final String INITIAL_ADMINISTRATOR = "INITIAL_ADMINISTRATOR";
    public static final String PENDING = "PENDING";
    public static final String COMPLETED = "COMPLETED";

    private PlatformBootstrapState() {}
}
