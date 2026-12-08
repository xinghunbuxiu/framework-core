package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;

/** Internal invocation envelope. Credentials are never part of the business JSON body. */
public record InvocationRequest(
    String action,
    JsonNode input,
    String accessToken
) {}
