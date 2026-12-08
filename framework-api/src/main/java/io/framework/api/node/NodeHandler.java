package io.framework.api.node;

import com.fasterxml.jackson.databind.JsonNode;
import io.framework.api.security.AuthenticatedContext;

@FunctionalInterface
public interface NodeHandler {
    JsonNode handle(JsonNode input, AuthenticatedContext context);
}
