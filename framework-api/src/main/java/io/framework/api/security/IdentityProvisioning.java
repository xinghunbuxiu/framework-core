package io.framework.api.security;

import java.util.UUID;

/**
 * Creates only a platform HUMAN identity Node; credentials and login methods remain plugin-owned.
 */
public interface IdentityProvisioning {
    UUID createHumanIdentity(String displayName);
}
