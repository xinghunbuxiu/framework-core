package io.framework.api.node;

import com.fasterxml.jackson.databind.JsonNode;
import io.framework.api.security.AuthenticatedContext;

/** Executes one declared Node action under the authenticated context supplied by Gate. */
@FunctionalInterface
public interface NodeHandler {
    JsonNode handle(JsonNode input, AuthenticatedContext context);
}
