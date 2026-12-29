package io.framework.core.node;

import java.util.UUID;

/** Supplies the current platform Node availability used to admit or reject Gate invocations. */
public interface NodeAvailability {
    boolean isActive(UUID nodeId);
}
