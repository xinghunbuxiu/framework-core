package io.framework.api.security;

/** Required startup authentication capability. Every validation checks current credential state. */
public interface ServiceAuthentication {
    TokenIssue issue(String clientId, String clientSecret);

    AuthenticatedContext validate(String bearerToken);

    record TokenIssue(String accessToken, String tokenType, long expiresIn) {}
}
