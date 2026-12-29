package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

/** Internal invocation envelope; SERVICE and HUMAN credentials remain independent. */
public record InvocationRequest(
        String action,
        JsonNode input,
        String serviceAccessToken,
        String humanAccessToken,
        String delegatedHumanAssertion,
        UUID correlationId) {
    public InvocationRequest {
        java.util.Objects.requireNonNull(correlationId, "correlationId is required");
    }
}
