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
    private final Set<String> allowedServiceClientIds;

    public OAuthIntrospectionController(
        ServiceTokenService serviceTokens,
        OAuthTokenService oauthTokens,
        @Value("${framework.auth.oauth.introspection.allowed-service-client-ids:}") String configuredClientIds
    ) {
        this.serviceTokens = serviceTokens;
        this.oauthTokens = oauthTokens;
        this.allowedServiceClientIds = Arrays.stream(configuredClientIds.split(","))
            .map(String::trim).filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    @PostMapping("/introspect")
    public OAuthTokenService.TokenIntrospection introspect(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @Valid @RequestBody IntrospectionRequest request
    ) {
        if (authorization == null || !authorization.startsWith("Bearer "))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "SERVICE bearer token is required");
        AuthenticatedContext service = serviceTokens.validate(authorization);
        if (allowedServiceClientIds.isEmpty() || !allowedServiceClientIds.contains(service.clientId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "SERVICE client is not allowed to introspect OAuth tokens");
        return oauthTokens.introspect(request.token(), request.resource());
    }

    public record IntrospectionRequest(@NotBlank String token, @NotBlank String resource) {}
}
