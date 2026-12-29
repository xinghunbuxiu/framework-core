package io.framework.api.plugin;

import java.util.Objects;

/**
 * One trusted, process-lifetime platform plugin; all implementations and resources belong to its
 * own JAR.
 */
public record StartupPluginDefinition(String pluginId, Class<?> resourceOwner) {
    public StartupPluginDefinition {
        if (pluginId == null || !pluginId.matches("[a-z][a-z0-9]*(\\.[a-z][a-z0-9-]*)+"))
            throw new IllegalArgumentException("Invalid startup plugin ID");
        Objects.requireNonNull(resourceOwner, "resourceOwner");
    }
}
