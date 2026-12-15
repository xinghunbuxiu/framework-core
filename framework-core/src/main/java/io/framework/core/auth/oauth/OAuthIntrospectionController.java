package io.framework.core.auth.oauth;

import io.framework.api.security.AuthenticatedContext;
import jakarta.servlet.http.HttpServletResponse;
import io.framework.core.observability.RuntimeEventRecorder;
import io.framework.core.observability.context.CorrelationContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import io.framework.core.auth.human.DelegatedHumanAssertionService;
import io.framework.core.auth.service.ServiceTokenService;
@RestController
@RequestMapping("/oauth")
public class OAuthIntrospectionController {
    private final ServiceTokenService serviceTokens;
    private final OAuthTokenService oauthTokens;
    private final DelegatedHumanAssertionService delegatedAssertions;
    private final Set<String> allowedServiceClientIds;
    @Autowired(required = false)
    private RuntimeEventRecorder runtimeEvents;

    public OAuthIntrospectionController(
        ServiceTokenService serviceTokens,
        OAuthTokenService oauthTokens,
        DelegatedHumanAssertionService delegatedAssertions,
        @Value("${framework.auth.oauth.introspection.allowed-service-client-ids:}") String configuredClientIds
    ) {
        this.serviceTokens = serviceTokens;
        this.oauthTokens = oauthTokens;
        this.delegatedAssertions = delegatedAssertions;
        this.allowedServiceClientIds = Arrays.stream(configuredClientIds.split(","))
            .map(String::trim).filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    @PostMapping("/introspect")
    public OAuthIntrospectionResponse introspect(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @Valid @RequestBody IntrospectionRequest request,
        HttpServletResponse response
    ) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        AuthenticatedContext service = requireTrustedService(authorization);
        OAuthTokenService.TokenIntrospection result = oauthTokens.introspect(request.token(), request.resource());
        if (!result.active()) {
            emitAuth("OAUTH_INTROSPECT", RuntimeEventRecorder.Outcome.REJECTED, "INACTIVE_TOKEN",
                null, service.serviceNodeId(), HttpStatus.OK.value(),
                "Introspection returned inactive for requested resource");
        }
        return new OAuthIntrospectionResponse(result.active(), result.clientId(), result.subject(),
            result.sessionId(), result.resource(), result.scope(), result.expiresAt());
    }

    @PostMapping("/delegate-human")
    public DelegatedHumanAssertion delegateHuman(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @Valid @RequestBody IntrospectionRequest request,
        HttpServletResponse response
    ) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        AuthenticatedContext service = requireTrustedService(authorization);
        OAuthTokenService.TokenIntrospection token = oauthTokens.introspect(request.token(), request.resource());
        if (!token.active() || token.scope() == null
            || !java.util.Arrays.asList(token.scope().split("\\s+")).contains("mcp:tools")) {
            emitAuth("HUMAN_DELEGATE", RuntimeEventRecorder.Outcome.REJECTED, "DELEGATE_DENIED",
                null, service.serviceNodeId(), HttpStatus.UNAUTHORIZED.value(),
                "Delegated HUMAN assertion denied");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                "OAuth token is inactive or lacks the MCP tools scope");
        }
        var delegated = delegatedAssertions.issue(service, token, CorrelationContext.current());
        emitAuth("HUMAN_DELEGATE", RuntimeEventRecorder.Outcome.SUCCEEDED, "DELEGATE_OK",
            java.util.UUID.fromString(token.subject()), service.serviceNodeId(), HttpStatus.OK.value(),
            "Delegated HUMAN assertion issued");
        return new DelegatedHumanAssertion(delegated.authorization(), delegated.expiresIn());
    }

    private void emitAuth(String operation, RuntimeEventRecorder.Outcome outcome, String reasonCode,
                          java.util.UUID humanNodeId, java.util.UUID serviceNodeId,
                          Integer httpStatus, String diagnostic) {
        if (runtimeEvents == null) return;
        runtimeEvents.recordAuthEvent(CorrelationContext.current(), "OAUTH", operation, outcome,
            reasonCode, humanNodeId, serviceNodeId, httpStatus);
    }

    private AuthenticatedContext requireTrustedService(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer "))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "SERVICE bearer token is required");
        AuthenticatedContext service = serviceTokens.validate(authorization);
        if (allowedServiceClientIds.isEmpty() || !allowedServiceClientIds.contains(service.clientId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "SERVICE client is not allowed to delegate HUMAN access");
        return service;
    }

    public record DelegatedHumanAssertion(String authorization, long expiresIn) {}

    public record OAuthIntrospectionResponse(boolean active, String clientId, String subject,
        String sessionId, String resource, String scope, long expiresAt) {}

    public record IntrospectionRequest(@NotBlank String token, @NotBlank String resource) {}
}
