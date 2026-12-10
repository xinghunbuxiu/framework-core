package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;

/** Internal invocation envelope; SERVICE and HUMAN credentials remain independent. */
public record InvocationRequest(
    String action,
    JsonNode input,
    String serviceAccessToken,
    String humanAccessToken
) {}
