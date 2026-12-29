package io.framework.api.security;

/** Atomically consumes a delegation bound to an already verified transport SERVICE. */
public interface DelegatedHumanAuthentication {
    AuthenticatedContext consume(String assertion, AuthenticatedContext transportService);
}
