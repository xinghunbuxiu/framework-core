package io.framework.api.node;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Trusted startup contribution to an existing system Node. Ordinary dynamically installed business
 * plugins cannot publish these into the parent container.
 */
public record SystemNodeContribution(
        NodeManifest manifest,
        Map<String, NodeHandler> handlers,
        List<String> administratorActions) {
    public SystemNodeContribution {
        Objects.requireNonNull(manifest, "manifest");
        handlers = Map.copyOf(handlers);
        administratorActions = List.copyOf(administratorActions);
        if (!handlers.keySet().containsAll(administratorActions))
            throw new IllegalArgumentException(
                    "Administrator actions must belong to this contribution");
    }
}
