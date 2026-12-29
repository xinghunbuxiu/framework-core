package io.framework.api.security;

import java.util.UUID;

/**
 * Platform authorization boundary; authentication plugins cannot grant themselves administrator
 * membership.
 */
public interface PlatformAdministration {
    UUID requireHumanAdministrator(AuthenticatedContext context);
}
