package io.framework.core.security;

import io.framework.api.security.DelegatedHumanAuthentication;
import io.framework.api.security.HumanAuthentication;
import io.framework.api.security.ServiceAuthentication;
import java.util.List;
import org.springframework.stereotype.Component;

/** Ambiguous security implementations fail startup even when one is marked Primary. */
@Component
public final class AuthenticationCapabilityGuard {
    public AuthenticationCapabilityGuard(
            List<ServiceAuthentication> services,
            List<HumanAuthentication> humans,
            List<DelegatedHumanAuthentication> delegations) {
        requireSingle(services, ServiceAuthentication.class);
        requireSingle(humans, HumanAuthentication.class);
        requireSingle(delegations, DelegatedHumanAuthentication.class);
    }

    private static void requireSingle(List<?> implementations, Class<?> capability) {
        if (implementations.size() != 1)
            throw new IllegalStateException(
                    "Exactly one authentication capability is required: "
                            + capability.getSimpleName());
    }
}
