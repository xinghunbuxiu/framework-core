package io.framework.api.security;

import java.util.Map;
import java.util.UUID;

public record AuthenticatedContext(
    String clientId,
    UUID serviceNodeId,
    UUID humanNodeId,
    Map<String, Object> attributes
) {
    public AuthenticatedContext {
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }
}
