package io.framework.mcp.gate;

public record OAuthTokenIntrospection(
        boolean active,
        String clientId,
        String subject,
        String sessionId,
        String resource,
        String scope,
        long expiresAt) {}
