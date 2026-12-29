package io.framework.core.gate;

import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.security.DelegatedHumanAuthentication;
import io.framework.api.security.HumanAuthentication;
import io.framework.api.security.ServiceAuthentication;
import io.framework.core.authorization.FrameworkActionAuthorization;
import io.framework.core.observability.RuntimeEventRecorder;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class RelationBasedInvocationSecurity implements InvocationSecurity {

    private final ServiceAuthentication serviceTokens;

    private final HumanAuthentication humanTokens;

    private final DelegatedHumanAuthentication delegatedAssertions;

    private final AuthPolicyRegistry policies;

    private final FrameworkActionAuthorization actionAuthorization;

    private final RuntimeEventRecorder runtimeEvents;

    @Autowired
    public RelationBasedInvocationSecurity(
            ServiceAuthentication serviceTokens,
            HumanAuthentication humanTokens,
            DelegatedHumanAuthentication delegatedAssertions,
            AuthPolicyRegistry policies,
            FrameworkActionAuthorization actionAuthorization,
            RuntimeEventRecorder runtimeEvents) {
        this.serviceTokens = serviceTokens;
        this.humanTokens = humanTokens;
        this.delegatedAssertions = delegatedAssertions;
        this.policies = policies;
        this.actionAuthorization = actionAuthorization;
        this.runtimeEvents = runtimeEvents;
    }

    @Override
    public AuthenticatedContext authenticateAndAuthorize(
            NodeManifest.Entry entry, InvocationRequest request) {
        long startedAt = System.nanoTime();
        AtomicReference<AuthenticatedContext> authenticatedContext = new AtomicReference<>();
        try {
            AuthenticatedContext context =
                    authenticateAndAuthorizeInternal(entry, request, authenticatedContext);
            if (request != null)
                runtimeEvents.recordSecurityDecision(
                        request.correlationId(),
                        entry.action(),
                        context,
                        true,
                        null,
                        "SECURITY_CHECKS_PASSED",
                        elapsedMillis(startedAt));
            return context;
        } catch (RuntimeException exception) {
            if (request != null) {
                Integer status =
                        exception instanceof ResponseStatusException response
                                ? response.getStatusCode().value()
                                : null;
                String reason =
                        status == null
                                ? "SECURITY_CHECK_FAILED"
                                : status == 401
                                        ? "AUTHENTICATION_REJECTED"
                                        : status == 403
                                                ? "AUTHORIZATION_REJECTED"
                                                : "SECURITY_CHECK_FAILED";
                runtimeEvents.recordSecurityDecision(
                        request.correlationId(),
                        entry.action(),
                        authenticatedContext.get(),
                        false,
                        status,
                        reason,
                        elapsedMillis(startedAt));
            }
            throw exception;
        }
    }

    private AuthenticatedContext authenticateAndAuthorizeInternal(
            NodeManifest.Entry entry,
            InvocationRequest request,
            AtomicReference<AuthenticatedContext> authenticatedContext) {
        AuthPolicyRegistry.Policy policy = policies.find(entry.action());
        if (policy == null)
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "No Auth policy is registered for this entry");
        if (entry.humanAuthentication() != policy.humanAuthentication()
                || entry.clientAuthentication() != policy.clientAuthentication()
                || entry.authorization() != policy.authorization()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Gate and Auth manifest policy projections do not match");
        }
        if (request == null)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invocation request is required");
        PrincipalRequirements requirements = requireCredentialShape(policy, request);
        boolean serviceRequired = requirements.serviceRequired();
        boolean humanRequired = requirements.humanRequired();
        boolean delegatedHumanSupplied = requirements.delegatedHumanSupplied();
        boolean transportServiceAllowed = requirements.transportServiceAllowed();
        // A delegated assertion is cryptographically bound to the MCP transport SERVICE.
        // For HUMAN-only actions that SERVICE authenticates the delegation channel; it is
        AuthenticatedContext service =
                transportServiceAllowed
                        ? serviceTokens.validate(request.serviceAccessToken())
                        : null;
        AuthenticatedContext human = null;
        if (humanRequired) {
            human =
                    delegatedHumanSupplied
                            ? delegatedAssertions.consume(
                                    request.delegatedHumanAssertion(), service)
                            : humanTokens.validate(request.humanAccessToken());
        }
        AuthenticatedContext actionService = serviceRequired ? service : null;
        AuthenticatedContext authenticated;
        if (actionService == null && human == null) {
            authenticated = new AuthenticatedContext(null, null, null, Map.of());
        } else if (actionService == null) {
            authenticated = human;
        } else if (human == null) {
            authenticated = actionService;
        } else {
            Map<String, Object> attributes = new LinkedHashMap<>(actionService.attributes());
            human.attributes()
                    .forEach(
                            (key, value) -> {
                                String namespacedKey = "human." + key;
                                if (attributes.putIfAbsent(namespacedKey, value) != null)
                                    throw new ResponseStatusException(
                                            HttpStatus.FORBIDDEN,
                                            "Authenticated principal attribute namespace collision");
                            });
            authenticated =
                    new AuthenticatedContext(
                            actionService.clientId(),
                            actionService.serviceNodeId(),
                            human.humanNodeId(),
                            attributes);
        }
        authenticatedContext.set(authenticated);
        if (policy.authorization() == NodeManifest.Requirement.REQUIRED) {
            actionAuthorization.authorize(
                    policy.nodeId(),
                    entry.action(),
                    authenticated,
                    serviceRequired,
                    humanRequired,
                    request.correlationId());
        }
        return authenticated;
    }

    private long elapsedMillis(long startedAt) {
        return Math.max(0, (System.nanoTime() - startedAt) / 1_000_000);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private PrincipalRequirements requireCredentialShape(
            AuthPolicyRegistry.Policy policy, InvocationRequest request) {
        boolean serviceRequired =
                policy.clientAuthentication() == NodeManifest.Requirement.REQUIRED;
        boolean humanRequired = policy.humanAuthentication() == NodeManifest.Requirement.REQUIRED;
        boolean serviceSupplied = hasText(request.serviceAccessToken());
        boolean ordinaryHumanSupplied = hasText(request.humanAccessToken());
        boolean delegatedHumanSupplied = hasText(request.delegatedHumanAssertion());
        if (ordinaryHumanSupplied && delegatedHumanSupplied)
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Ordinary and delegated HUMAN credentials are mutually exclusive");
        boolean humanSupplied = ordinaryHumanSupplied || delegatedHumanSupplied;
        if (delegatedHumanSupplied && !humanRequired)
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Delegated HUMAN assertions require a HUMAN-authenticated action");
        if (delegatedHumanSupplied && !serviceSupplied)
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Delegated HUMAN assertions require their bound transport SERVICE credential");
        // deliberately not promoted to an action principal or checked for an App grant.
        boolean transportServiceAllowed = serviceRequired || delegatedHumanSupplied;
        if (transportServiceAllowed != serviceSupplied || humanRequired != humanSupplied) {
            if ((transportServiceAllowed && !serviceSupplied)
                    || (humanRequired && !humanSupplied)) {
                throw new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Credentials for every required principal must be supplied");
            }
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Credentials were supplied for a principal not required by this entry");
        }
        return new PrincipalRequirements(
                serviceRequired, humanRequired, delegatedHumanSupplied, transportServiceAllowed);
    }

    private record PrincipalRequirements(
            boolean serviceRequired,
            boolean humanRequired,
            boolean delegatedHumanSupplied,
            boolean transportServiceAllowed) {}
}
