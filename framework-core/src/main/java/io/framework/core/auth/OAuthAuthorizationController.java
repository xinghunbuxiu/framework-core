package io.framework.core.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import io.framework.api.security.AuthenticatedContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/oauth")
public class OAuthAuthorizationController {
    private final HumanTokenService humanTokens;
    private final OAuthAuthorizationService authorizations;
    private final Set<String> allowedOrigins;

    public OAuthAuthorizationController(
        HumanTokenService humanTokens,
        OAuthAuthorizationService authorizations,
        @Value("${framework.auth.browser.allowed-origins:}") String configuredOrigins
    ) {
        this.humanTokens = humanTokens;
        this.authorizations = authorizations;
        this.allowedOrigins = Arrays.stream(configuredOrigins.split(","))
            .map(String::trim).filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    @GetMapping("/authorize")
    public ResponseEntity<OAuthAuthorizationService.PendingAuthorization> authorize(
        @CookieValue(name = HumanBrowserSessionController.ACCESS_COOKIE, required = false) String accessToken,
        @RequestParam("response_type") String responseType,
        @RequestParam("client_id") String clientId,
        @RequestParam("redirect_uri") String redirectUri,
        @RequestParam("resource") String resourceUri,
        @RequestParam("scope") String scope,
        @RequestParam("code_challenge") String codeChallenge,
        @RequestParam("code_challenge_method") String codeChallengeMethod,
        @RequestParam("state") String state
    ) {
        if (!"code".equals(responseType))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only response_type=code is supported");
        AuthenticatedContext human = humanTokens.validate(requireAccessToken(accessToken));
        List<String> scopes = Arrays.stream(scope.trim().split("\\s+"))
            .filter(value -> !value.isBlank()).distinct().toList();
        var pending = authorizations.begin(human, clientId, redirectUri, resourceUri,
            scopes, codeChallenge, codeChallengeMethod, state);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(pending);
    }

    @PostMapping("/authorize/decision")
    public ResponseEntity<Void> decide(
        @CookieValue(name = HumanBrowserSessionController.ACCESS_COOKIE, required = false) String accessToken,
        @Valid @RequestBody DecisionRequest request,
        HttpServletRequest httpRequest
    ) {
        requireAllowedOrigin(httpRequest);
        AuthenticatedContext human = humanTokens.validate(requireAccessToken(accessToken));
        String redirect = authorizations.decide(human, request.requestId(), request.csrfToken(), request.approved());
        return ResponseEntity.status(HttpStatus.FOUND)
            .cacheControl(CacheControl.noStore())
            .location(URI.create(redirect))
            .build();
    }

    private String requireAccessToken(String value) {
        if (value == null || value.isBlank())
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HUMAN browser session is required");
        return value;
    }

    private void requireAllowedOrigin(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || origin.isBlank() || !allowedOrigins.contains(origin))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Browser request Origin is not allowed");
    }

    public record DecisionRequest(
        @NotNull java.util.UUID requestId,
        @NotBlank String csrfToken,
        boolean approved
    ) {}
}
