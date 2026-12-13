package io.framework.core.auth;

import io.framework.api.security.AuthenticatedContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/auth/oauth/clients")
public class OAuthClientController {
    private final OAuthClientService clients;
    private final HumanTokenService humanTokens;
    private final PlatformAdministratorGuard administrators;

    public OAuthClientController(OAuthClientService clients, HumanTokenService humanTokens,
                                 PlatformAdministratorGuard administrators) {
        this.clients = clients;
        this.humanTokens = humanTokens;
        this.administrators = administrators;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OAuthClientDtos.IssuedClient create(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @Valid @RequestBody CreateBody body) {
        UUID actor = administrator(authorization);
        return clients.create(new OAuthClientDtos.CreateRequest(body.clientName(), body.clientType(),
            body.redirectUris(), body.allowedScopes(), body.allowedResources()), actor);
    }

    @GetMapping
    public List<OAuthClientDtos.ClientView> list(
        @RequestHeader(value = "Authorization", required = false) String authorization) {
        administrator(authorization);
        return clients.list();
    }

    @PostMapping("/{id}/rotate-secret")
    public OAuthClientDtos.IssuedClient rotateSecret(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @PathVariable UUID id, @Valid @RequestBody RevisionBody body) {
        administrator(authorization);
        return clients.rotateSecret(id, body.expectedRevision());
    }

    @PostMapping("/{id}/revoke")
    public OAuthClientDtos.ClientView revoke(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @PathVariable UUID id, @Valid @RequestBody RevisionBody body) {
        administrator(authorization);
        return clients.revoke(id, body.expectedRevision());
    }

    private UUID administrator(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer "))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HUMAN bearer token is required");
        AuthenticatedContext context = humanTokens.validate(authorization);
        return administrators.requireHumanAdministrator(context);
    }

    public record CreateBody(@NotBlank String clientName, @NotBlank String clientType,
        @NotNull List<@NotBlank String> redirectUris,
        @NotNull List<@NotBlank String> allowedScopes,
        @NotNull List<@NotBlank String> allowedResources) {}

    public record RevisionBody(@Positive long expectedRevision) {}
}
