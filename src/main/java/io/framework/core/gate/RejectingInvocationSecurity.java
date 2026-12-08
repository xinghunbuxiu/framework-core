package io.framework.core.gate;

import io.framework.core.auth.ServiceTokenService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Auth adapter backed by Auth's independent policy index. Unsupported HUMAN
 * authentication and Framework authorization remain fail-closed.
 */
@Component
public class RejectingInvocationSecurity implements InvocationSecurity {
    private final ServiceTokenService tokens;
    private final AuthPolicyRegistry policies;

    @Autowired
    public RejectingInvocationSecurity(ServiceTokenService tokens, AuthPolicyRegistry policies) {
        this.tokens = tokens;
        this.policies = policies;
    }

    @Override
    public AuthenticatedContext authenticateAndAuthorize(
        NodeManifest.Entry entry,
        InvocationRequest request
    ) {
        AuthPolicyRegistry.Policy policy = policies.find(entry.action());
        if (policy == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No Auth policy is registered for this entry");
        }
        if (entry.humanAuthentication() != policy.humanAuthentication()
            || entry.clientAuthentication() != policy.clientAuthentication()
            || entry.authorization() != policy.authorization()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Gate and Auth manifest policy projections do not match");
        }
        if (policy.humanAuthentication() == NodeManifest.Requirement.REQUIRED
            || policy.authorization() == NodeManifest.Requirement.REQUIRED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Required HUMAN authentication or Framework authorization policy is not configured");
        }
        if (policy.clientAuthentication() == NodeManifest.Requirement.NOT_REQUIRED
            && (request == null || request.accessToken() == null || request.accessToken().isBlank())) {
            return new AuthenticatedContext(null, null, null, java.util.Map.of());
        }
        if (request == null || request.accessToken() == null || request.accessToken().isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "SERVICE bearer token is required");
        }
        return tokens.validate(request.accessToken());
    }
}
