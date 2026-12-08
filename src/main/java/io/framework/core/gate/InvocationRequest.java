package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;

public record InvocationRequest(
    String action,
    JsonNode input,
    String clientId,
    String clientSecret,
    String accessToken
) {}
