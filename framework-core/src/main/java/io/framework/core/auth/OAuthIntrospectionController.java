package io.framework.core.auth;

import io.framework.api.security.AuthenticatedContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/oauth")
public class OAuthIntrospectionController {
    private final ServiceTokenService serviceTokens;
    private final OAuthTokenService oauthTokens;
    private final HumanTokenService humanTokens;
    private final Set<String> allowedServiceClientIds;

    public OAuthIntrospectionController(
        ServiceTokenService serviceTokens,
        OAuthTokenService oauthTokens,
        HumanTokenService humanTokens,
        @Value("${framework.auth.oauth.introspection.allowed-service-client-ids:}") String configuredClientIds
    ) {
        this.serviceTokens = serviceTokens;
        this.oauthTokens = oauthTokens;
        this.humanTokens = humanTokens;
        this.allowedServiceClientIds = Arrays.stream(configuredClientIds.split(","))
            .map(String::trim).filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    @PostMapping("/introspect")
    public OAuthTokenService.TokenIntrospection introspect(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @Valid @RequestBody IntrospectionRequest request
    ) {
        requireTrustedService(authorization);
        return oauthTokens.introspect(request.token(), request.resource());
    }

    @PostMapping("/delegate-human")
    public DelegatedHumanAssertion delegateHuman(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @Valid @RequestBody IntrospectionRequest request
    ) {
        AuthenticatedContext service = requireTrustedService(authorization);
        OAuthTokenService.TokenIntrospection token = oauthTokens.introspect(request.token(), request.resource());
        if (!token.active() || token.scope() == null
            || !java.util.Arrays.asList(token.scope().split("\\s+")).contains("mcp:tools"))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                "OAuth token is inactive or lacks the MCP tools scope");
        var delegated = humanTokens.issueDelegatedAccess(
            java.util.UUID.fromString(token.sessionId()),
            java.util.UUID.fromString(token.subject()));
        return new DelegatedHumanAssertion("Bearer " + delegated.accessToken(), delegated.expiresIn());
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

    public record IntrospectionRequest(@NotBlank String token, @NotBlank String resource) {}
}
