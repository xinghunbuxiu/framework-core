package io.framework.core.gate;

import org.springframework.stereotype.Component;

/**
 * Fail-closed adapter used until the Auth Node supplies the real implementation.
 * It prevents a newly registered external entry from being callable without security.
 */
@Component
public class RejectingInvocationSecurity implements InvocationSecurity {
    @Override
    public AuthenticatedContext authenticateAndAuthorize(
        NodeManifest.Entry entry,
        InvocationRequest request
    ) {
        throw new IllegalStateException("Auth Node is not configured; invocation is denied");
    }
}
