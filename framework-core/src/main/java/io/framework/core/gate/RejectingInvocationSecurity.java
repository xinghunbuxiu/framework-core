package io.framework.core.gate;

import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;

import io.framework.core.auth.HumanTokenService;
import io.framework.core.auth.ServiceTokenService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class RejectingInvocationSecurity implements InvocationSecurity {
    private final ServiceTokenService serviceTokens;
    private final HumanTokenService humanTokens;
    private final AuthPolicyRegistry policies;

    @Autowired
    public RejectingInvocationSecurity(ServiceTokenService serviceTokens,
        HumanTokenService humanTokens, AuthPolicyRegistry policies) {
        this.serviceTokens = serviceTokens;
        this.humanTokens = humanTokens;
        this.policies = policies;
    }

    @Override
    public AuthenticatedContext authenticateAndAuthorize(NodeManifest.Entry entry, InvocationRequest request) {
        AuthPolicyRegistry.Policy policy = policies.find(entry.action());
        if (policy == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No Auth policy is registered for this entry");
        if (entry.humanAuthentication() != policy.humanAuthentication()
            || entry.clientAuthentication() != policy.clientAuthentication()
            || entry.authorization() != policy.authorization()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Gate and Auth manifest policy projections do not match");
        }
        if (policy.authorization() == NodeManifest.Requirement.REQUIRED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Required Framework authorization policy is not configured");
        }
        if (request == null || request.accessToken() == null || request.accessToken().isBlank()) {
            if (policy.humanAuthentication() == NodeManifest.Requirement.REQUIRED
                || policy.clientAuthentication() == NodeManifest.Requirement.REQUIRED) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Bearer token is required");
            }
            return new AuthenticatedContext(null, null, null, java.util.Map.of());
        }
        if (policy.humanAuthentication() == NodeManifest.Requirement.REQUIRED) {
            if (policy.clientAuthentication() == NodeManifest.Requirement.REQUIRED) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Combined HUMAN and SERVICE authentication is not supported");
            }
            return humanTokens.validate(request.accessToken());
        }
        if (policy.clientAuthentication() == NodeManifest.Requirement.REQUIRED) {
            return serviceTokens.validate(request.accessToken());
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Token supplied but no authentication mechanism is required");
    }
}
