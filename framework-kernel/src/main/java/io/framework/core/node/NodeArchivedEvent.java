package io.framework.core.node;

import java.util.UUID;

public record NodeArchivedEvent(UUID nodeId) {
    public NodeArchivedEvent {
        if (nodeId == null) throw new IllegalArgumentException("nodeId is required");
    }
}
