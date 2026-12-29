package io.framework.auth.internal;

import io.framework.api.security.AuthenticatedContext;
import io.framework.api.security.AuthenticationProvisioning;
import io.framework.api.security.FrameworkServiceCredentialFile;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.auth.internal.service.ServiceCredentialService;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public final class AuthenticationProvisioningAdapter implements AuthenticationProvisioning {
    private final HumanIdentityService humans;
    private final ServiceCredentialService services;

    public AuthenticationProvisioningAdapter(
            HumanIdentityService humans, ServiceCredentialService services) {
        this.humans = humans;
        this.services = services;
    }

    @Override
    public UUID createInitialHuman(String displayName, String identifier, String password) {
        return humans.create(displayName, identifier, password).humanIdentityNodeId();
    }

    @Override
    public boolean hasCredentialHistory(UUID instanceId) {
        return services.hasCredentialHistory(instanceId);
    }

    @Override
    public FrameworkServiceCredentialFile.Credential newCredentialMaterial() {
        return services.newCredentialMaterial();
    }

    @Override
    public void ensureBuiltIn(
            AuthenticatedContext administrator,
            UUID instanceId,
            UUID identityId,
            FrameworkServiceCredentialFile.Credential credential) {
        services.ensureBuiltIn(administrator, instanceId, identityId, credential);
    }
}
