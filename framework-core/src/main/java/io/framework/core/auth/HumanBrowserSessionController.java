package io.framework.core.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Browser-only HUMAN session handoff for interactive authorization flows.
 * The existing JSON bearer-token API remains unchanged for non-browser clients.
 */
@RestController
@RequestMapping("/auth/human/browser")
public class HumanBrowserSessionController {
    static final String ACCESS_COOKIE = "fw_human_access";
    static final String REFRESH_COOKIE = "fw_human_refresh";
    private static final Duration ACCESS_COOKIE_TTL = Duration.ofMinutes(5);
    private static final Duration REFRESH_COOKIE_TTL = Duration.ofDays(30);

    private final HumanIdentityService identities;
    private final HumanTokenService tokens;
    private final Set<String> allowedOrigins;
    private final boolean secureCookies;

    public HumanBrowserSessionController(
        HumanIdentityService identities,
        HumanTokenService tokens,
        @Value("${framework.auth.browser.allowed-origins:}") String configuredOrigins,
        @Value("${framework.auth.browser.cookie-secure:true}") boolean secureCookies
    ) {
        this.identities = identities;
        this.tokens = tokens;
        this.allowedOrigins = Arrays.stream(configuredOrigins.split(","))
            .map(String::trim).filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
        this.secureCookies = secureCookies;
    }

    @PostMapping("/login")
    public BrowserSessionView login(
        @Valid @RequestBody LoginRequest request,
        HttpServletRequest httpRequest,
        HttpServletResponse response
    ) {
        requireAllowedOrigin(httpRequest);
        var principal = identities.authenticatePassword(request.identifier(), request.password());
        writeCookies(response, tokens.issue(principal));
        return new BrowserSessionView("ACTIVE");
    }

    @PostMapping("/refresh")
    public BrowserSessionView refresh(
        @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
        HttpServletRequest httpRequest,
        HttpServletResponse response
    ) {
        requireAllowedOrigin(httpRequest);
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Browser refresh session is required");
        }
        writeCookies(response, tokens.refresh(refreshToken));
        return new BrowserSessionView("ACTIVE");
    }

    @PostMapping("/logout")
    public BrowserSessionView logout(
        @CookieValue(name = ACCESS_COOKIE, required = false) String accessToken,
        @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
        HttpServletRequest httpRequest,
        HttpServletResponse response
    ) {
        requireAllowedOrigin(httpRequest);
        if (accessToken != null && !accessToken.isBlank()) {
            try {
                var context = tokens.validate(accessToken);
                tokens.revokeSession((String) context.attributes().get("sessionId"));
            } catch (ResponseStatusException ignored) {
                // An expired access cookie must not prevent logout through the refresh credential.
            }
        }
        tokens.revokeRefreshSession(refreshToken);
        clearCookies(response);
        return new BrowserSessionView("SIGNED_OUT");
    }

    private void requireAllowedOrigin(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || origin.isBlank() || !allowedOrigins.contains(origin)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Browser request Origin is not allowed");
        }
    }

    private void writeCookies(HttpServletResponse response, HumanTokenService.TokenIssue issue) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(
            ACCESS_COOKIE, issue.accessToken(), ACCESS_COOKIE_TTL, "/").toString());
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(
            REFRESH_COOKIE, issue.refreshToken(), REFRESH_COOKIE_TTL, "/auth/human/browser").toString());
    }

    private void clearCookies(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(ACCESS_COOKIE, "", Duration.ZERO, "/").toString());
        response.addHeader(HttpHeaders.SET_COOKIE,
            cookie(REFRESH_COOKIE, "", Duration.ZERO, "/auth/human/browser").toString());
    }

    private ResponseCookie cookie(String name, String value, Duration maxAge, String path) {
        return ResponseCookie.from(name, value)
            .httpOnly(true)
            .secure(secureCookies)
            .sameSite("Lax")
            .path(path)
            .maxAge(maxAge)
            .build();
    }

    public record LoginRequest(@NotBlank String identifier, @NotBlank String password) {}
    public record BrowserSessionView(String status) {}
}
