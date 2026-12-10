package io.framework.core.gate;

import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.auth.HumanTokenService;
import io.framework.core.auth.ServiceTokenService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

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
        if (policy == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN,
            "No Auth policy is registered for this entry");
        if (entry.humanAuthentication() != policy.humanAuthentication()
            || entry.clientAuthentication() != policy.clientAuthentication()
            || entry.authorization() != policy.authorization()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Gate and Auth manifest policy projections do not match");
        }
        if (policy.authorization() == NodeManifest.Requirement.REQUIRED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Required Framework authorization policy is not configured");
        }
        if (request == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "Invocation request is required");

        boolean serviceRequired = policy.clientAuthentication() == NodeManifest.Requirement.REQUIRED;
        boolean humanRequired = policy.humanAuthentication() == NodeManifest.Requirement.REQUIRED;
        boolean serviceSupplied = hasText(request.serviceAccessToken());
        boolean humanSupplied = hasText(request.humanAccessToken());

        if (serviceRequired != serviceSupplied || humanRequired != humanSupplied) {
            if ((serviceRequired && !serviceSupplied) || (humanRequired && !humanSupplied)) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Credentials for every required principal must be supplied");
            }
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                "Credentials were supplied for a principal not required by this entry");
        }

        if (!serviceRequired && !humanRequired)
            return new AuthenticatedContext(null, null, null, Map.of());

        AuthenticatedContext service = serviceRequired
            ? serviceTokens.validate(request.serviceAccessToken()) : null;
        AuthenticatedContext human = humanRequired
            ? humanTokens.validate(request.humanAccessToken()) : null;

        if (service == null) return human;
        if (human == null) return service;

        Map<String, Object> attributes = new LinkedHashMap<>(service.attributes());
        human.attributes().forEach((key, value) -> {
            String namespacedKey = "human." + key;
            if (attributes.putIfAbsent(namespacedKey, value) != null)
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Authenticated principal attribute namespace collision");
        });
        return new AuthenticatedContext(service.clientId(), service.serviceNodeId(),
            human.humanNodeId(), attributes);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
