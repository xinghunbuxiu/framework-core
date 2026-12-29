package io.framework.api.security;

import java.util.UUID;

/** Trusted, one-shot platform bootstrap collaboration, unavailable as an anonymous remote entry. */
public interface AuthenticationProvisioning {
    UUID createInitialHuman(String displayName, String identifier, String password);

    boolean hasCredentialHistory(UUID instanceId);

    FrameworkServiceCredentialFile.Credential newCredentialMaterial();

    void ensureBuiltIn(
            AuthenticatedContext administrator,
            UUID instanceId,
            UUID identityId,
            FrameworkServiceCredentialFile.Credential credential);
}
