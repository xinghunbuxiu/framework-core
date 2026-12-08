package io.framework.api.plugin;

import io.framework.api.node.NodeHandler;
import java.util.Map;

public record NodeContribution(String contributionKey, Map<String, NodeHandler> handlers) {
    public NodeContribution {
        if (contributionKey == null || contributionKey.isBlank())
            throw new IllegalArgumentException("contributionKey is required");
        if (handlers == null || handlers.isEmpty())
            throw new IllegalArgumentException("handlers are required");
        handlers = Map.copyOf(handlers);
    }
}
