package io.framework.api.security;

/** Validates an ordinary HUMAN access token against current identity and session state. */
public interface HumanAuthentication {
    AuthenticatedContext validate(String bearerToken);
}
