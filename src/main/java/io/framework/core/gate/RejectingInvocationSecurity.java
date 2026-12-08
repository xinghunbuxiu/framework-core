package io.framework.core.gate;

import io.framework.core.auth.ServiceTokenService;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Gate's initial Auth adapter. It verifies the SERVICE bearer token online.
 * Human authentication and APP-specific authorization remain fail-closed until
 * their respective Auth policies are registered.
 */
@Component
public class RejectingInvocationSecurity implements InvocationSecurity {
    private final ServiceTokenService tokens;

    public RejectingInvocationSecurity(ServiceTokenService tokens) {
        this.tokens = tokens;
    }

    @Override
    public AuthenticatedContext authenticateAndAuthorize(
        NodeManifest.Entry entry,
        InvocationRequest request
    ) {
        if (entry.humanAuthentication() == NodeManifest.Requirement.REQUIRED
            || entry.authorization() == NodeManifest.Requirement.REQUIRED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Required HUMAN authentication or APP authorization policy is not configured");
        }
        if (entry.clientAuthentication() == NodeManifest.Requirement.NOT_REQUIRED
            && (request == null || request.accessToken() == null || request.accessToken().isBlank())) {
            return new AuthenticatedContext(null, null, null, java.util.Map.of());
        }
        if (request == null || request.accessToken() == null || request.accessToken().isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "SERVICE bearer token is required");
        }
        return tokens.validate(request.accessToken());
    }
}
