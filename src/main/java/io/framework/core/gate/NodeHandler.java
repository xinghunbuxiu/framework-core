package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;

@FunctionalInterface
public interface NodeHandler {
    JsonNode handle(JsonNode input, AuthenticatedContext context);
}
