package io.framework.core.plugin;

import java.util.List;

/** Stable outcome codes returned by plugin lifecycle administration actions. */
public final class PluginLifecycleOutcome {
    private PluginLifecycleOutcome() {}

    public static final String COMPLETED = "COMPLETED";
    public static final String PENDING = "PENDING";

    public static List<String> codes() {
        return List.of(COMPLETED, PENDING);
    }
}
