package io.framework.api.auth;

/**
 * Login-method extension owned by the authentication plugin. A company email, SMS or SSO plugin
 * implements this API without changing the platform kernel.
 */
public interface HumanLoginMethod {
    String PASSWORD = "password";

    String methodId();

    HumanPrincipal authenticate(Attempt attempt);

    /**
     * Proof is a password, one-time code or provider assertion; never log or persist it verbatim.
     */
    record Attempt(String identifier, String proof) {}
}
