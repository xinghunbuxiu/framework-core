package io.framework.auth.internal.human;

import io.framework.api.auth.HumanLoginMethod;
import io.framework.api.auth.HumanPrincipal;
import org.springframework.stereotype.Component;

/** Password is one login method, using the same extension point as email/SMS/SSO. */
@Component
public final class PasswordLoginMethod implements HumanLoginMethod {
    private final HumanIdentityService identities;

    public PasswordLoginMethod(HumanIdentityService identities) {
        this.identities = identities;
    }

    @Override
    public String methodId() {
        return PASSWORD;
    }

    @Override
    public HumanPrincipal authenticate(Attempt attempt) {
        return identities.authenticatePassword(attempt.identifier(), attempt.proof());
    }
}
