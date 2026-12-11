package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

/** Internal invocation envelope; SERVICE and HUMAN credentials remain independent. */
public record InvocationRequest(
    String action,
    JsonNode input,
    String serviceAccessToken,
    String humanAccessToken,
    UUID correlationId
) {
    public InvocationRequest(String action, JsonNode input, String serviceAccessToken,
                             String humanAccessToken) {
        this(action, input, serviceAccessToken, humanAccessToken, null);
    }
}
