package io.framework.core.node;

import java.util.UUID;

public interface NodeAvailability {
    boolean isActive(UUID nodeId);
}
