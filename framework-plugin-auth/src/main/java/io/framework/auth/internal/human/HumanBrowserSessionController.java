package io.framework.auth.internal.human;

import io.framework.api.security.AuthenticationEvents;
import io.framework.api.security.CorrelationContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Browser-only HUMAN session handoff for interactive authorization flows. The existing JSON
 * bearer-token API remains unchanged for non-browser clients.
 */
@RestController
@RequestMapping("/auth/human/browser")
public class HumanBrowserSessionController {
    public static final String ACCESS_COOKIE = "fw_human_access";
    public static final String REFRESH_COOKIE = "fw_human_refresh";
    private static final String OAUTH_AUTHORIZE_PATH = "/oauth/authorize";
    private static final Duration ACCESS_COOKIE_TTL = Duration.ofMinutes(5);
    private static final Duration REFRESH_COOKIE_TTL = Duration.ofDays(30);

    private final HumanInteractiveLoginService interactiveLogin;
    private final HumanLoginCaptchaService loginCaptcha;
    private final HumanTokenService tokens;
    private final Set<String> allowedOrigins;
    private final boolean secureCookies;

    @Autowired(required = false)
    private AuthenticationEvents runtimeEvents;

    public HumanBrowserSessionController(
            HumanInteractiveLoginService interactiveLogin,
            HumanLoginCaptchaService loginCaptcha,
            HumanTokenService tokens,
            @Value("${framework.auth.browser.allowed-origins:}") String configuredOrigins,
            @Value("${framework.auth.browser.cookie-secure:true}") boolean secureCookies) {
        this.interactiveLogin = interactiveLogin;
        this.loginCaptcha = loginCaptcha;
        this.tokens = tokens;
        this.allowedOrigins =
                Arrays.stream(configuredOrigins.split(","))
                        .map(String::trim)
                        .filter(value -> !value.isEmpty())
                        .collect(Collectors.toUnmodifiableSet());
        this.secureCookies = secureCookies;
    }

    @GetMapping("/continue")
    public ResponseEntity<String> continuePage(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
            @RequestParam(value = "return_to", required = false) String returnTo) {
        String safeReturnTo = safeReturnTo(returnTo);
        if (refreshToken == null || refreshToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(loginLocation(safeReturnTo))
                    .cacheControl(org.springframework.http.CacheControl.noStore())
                    .build();
        }
        String html =
                """
            <!doctype html>
            <html lang="en"><head>
              <meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
              <title>Continue to Framework</title>
              <style>
                body{font:16px system-ui,sans-serif;max-width:440px;margin:10vh auto;padding:24px;color:#202124}
                main{border:1px solid #dadce0;border-radius:12px;padding:28px}
                button{margin-top:18px;padding:11px 20px;border:0;border-radius:7px;background:#1a73e8;color:white;cursor:pointer}
              </style>
            </head><body><main>
              <h1>Continue your session</h1>
              <p>Your Framework session can be renewed securely.</p>
              <form method="post" action="/auth/human/browser/continue">
                <input type="hidden" name="return_to" value="%s">
                <button type="submit">Continue</button>
              </form>
            </main></body></html>
            """
                        .formatted(escapeHtml(safeReturnTo));
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_HTML)
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .header("X-Frame-Options", "DENY")
                .header(
                        "Content-Security-Policy",
                        "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'")
                .body(html);
    }

    @PostMapping(value = "/continue", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Void> continueSession(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
            @RequestParam(value = "return_to", required = false) String returnTo,
            HttpServletRequest httpRequest,
            HttpServletResponse response) {
        requireAllowedOrigin(httpRequest);
        String safeReturnTo = safeReturnTo(returnTo);
        if (refreshToken == null || refreshToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(loginLocation(safeReturnTo))
                    .cacheControl(org.springframework.http.CacheControl.noStore())
                    .build();
        }
        try {
            writeCookies(response, tokens.refresh(refreshToken));
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode() != HttpStatus.UNAUTHORIZED) throw exception;
            clearCookies(response);
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(loginLocation(safeReturnTo))
                    .cacheControl(org.springframework.http.CacheControl.noStore())
                    .build();
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .location(URI.create(safeReturnTo))
                .build();
    }

    private URI loginLocation(String returnTo) {
        return URI.create(
                org.springframework.web.util.UriComponentsBuilder.fromPath(
                                "/auth/human/browser/login")
                        .queryParam("return_to", returnTo)
                        .build()
                        .encode()
                        .toUriString());
    }

    @GetMapping("/login")
    public ResponseEntity<String> loginPage(
            @RequestParam(value = "return_to", required = false) String returnTo) {
        return loginPageResponse(HttpStatus.OK, safeReturnTo(returnTo), null);
    }

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<?> browserLogin(
            @RequestParam("identifier") String identifier,
            @RequestParam("password") String password,
            @RequestParam("captcha_challenge_id") String captchaChallengeId,
            @RequestParam("captcha_answer") String captchaAnswer,
            @RequestParam(value = "return_to", required = false) String returnTo,
            @CookieValue(name = REFRESH_COOKIE, required = false) String previousRefreshToken,
            HttpServletRequest httpRequest,
            HttpServletResponse response) {
        requireAllowedOrigin(httpRequest);
        String safeReturnTo = safeReturnTo(returnTo);
        try {
            var principal =
                    interactiveLogin.authenticate(
                            identifier, password, captchaChallengeId, captchaAnswer);
            tokens.revokeRefreshSession(
                    previousRefreshToken,
                    HumanSessionAuditRepository.RevocationReason.SESSION_REPLACED);
            writeCookies(response, tokens.issue(principal));
            emitAuth(
                    "HUMAN_LOGIN",
                    AuthenticationEvents.Outcome.SUCCEEDED,
                    "LOGIN_OK",
                    principal.humanIdentityNodeId(),
                    HttpStatus.FOUND.value(),
                    "Browser form login succeeded");
            return ResponseEntity.status(HttpStatus.FOUND)
                    .cacheControl(org.springframework.http.CacheControl.noStore())
                    .location(URI.create(safeReturnTo))
                    .build();
        } catch (ResponseStatusException exception) {
            emitAuth(
                    "HUMAN_LOGIN",
                    AuthenticationEvents.Outcome.REJECTED,
                    "LOGIN_FAILED",
                    null,
                    exception.getStatusCode().value(),
                    "Browser form login rejected");
            if (exception.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                return loginPageResponse(
                        HttpStatus.UNAUTHORIZED,
                        safeReturnTo,
                        "Invalid account or password. This Core browser sign-in is separate from the test console login.");
            }
            throw exception;
        }
    }

    private ResponseEntity<String> loginPageResponse(
            HttpStatus status, String safeReturnTo, String errorMessage) {
        HumanLoginCaptchaService.Challenge challenge = loginCaptcha.issue();
        String errorHtml =
                errorMessage == null || errorMessage.isBlank()
                        ? ""
                        : "<p class=\"error\" role=\"alert\">" + escapeHtml(errorMessage) + "</p>";
        String html =
                """
            <!doctype html>
            <html lang="en"><head>
              <meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
              <title>Sign in to Framework</title>
              <style>
                body{font:16px system-ui,sans-serif;max-width:440px;margin:10vh auto;padding:24px;color:#202124}
                main{border:1px solid #dadce0;border-radius:12px;padding:28px}
                label{display:block;margin:16px 0 6px}input{box-sizing:border-box;width:100%%;padding:11px;border:1px solid #aaa;border-radius:6px}
                button{margin-top:22px;padding:11px 20px;border:0;border-radius:7px;background:#1a73e8;color:white;cursor:pointer}
                .error{margin:0 0 16px;padding:12px;border-radius:8px;background:#fce8e6;color:#c5221f}
                .hint{color:#5f6368;font-size:14px}
              </style>
            </head><body><main>
              <h1>Sign in</h1>
              <p>Sign in to Framework Core to continue authorization. This is not the test-console page login.</p>
              %s
              <form method="post" action="/auth/human/browser/login" onsubmit="this.querySelector('button').disabled=true">
                <input type="hidden" name="return_to" value="%s">
                <label for="identifier">Account</label>
                <input id="identifier" name="identifier" autocomplete="username" required>
                <label for="password">Password</label>
                <input id="password" name="password" type="password" autocomplete="current-password" required>
                <input type="hidden" name="captcha_challenge_id" value="%s">
                <label for="captcha_answer">Verification code</label>
                <img src="%s" width="144" height="48" alt="Verification code">
                <input id="captcha_answer" name="captcha_answer" autocomplete="off" maxlength="5" required>
                <button type="submit">Sign in</button>
              </form>
              <p class="hint">Use the same HUMAN administrator account as the test console (admin).</p>
            </main></body></html>
            """
                        .formatted(
                                errorHtml,
                                escapeHtml(safeReturnTo),
                                challenge.challengeId(),
                                challenge.imageDataUri());
        return ResponseEntity.status(status)
                .contentType(MediaType.TEXT_HTML)
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .header("X-Frame-Options", "DENY")
                .header(
                        "Content-Security-Policy",
                        "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; form-action 'self'; base-uri 'none'; frame-ancestors 'none'")
                .body(html);
    }

    @PostMapping("/login")
    public BrowserSessionView login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse response) {
        requireAllowedOrigin(httpRequest);
        try {
            var principal =
                    interactiveLogin.authenticate(
                            request.identifier(),
                            request.password(),
                            request.captchaChallengeId(),
                            request.captchaAnswer());
            writeCookies(response, tokens.issue(principal));
            emitAuth(
                    "HUMAN_LOGIN",
                    AuthenticationEvents.Outcome.SUCCEEDED,
                    "LOGIN_OK",
                    principal.humanIdentityNodeId(),
                    HttpStatus.OK.value(),
                    "Browser JSON login succeeded");
            return new BrowserSessionView(HumanBrowserSessionStatus.ACTIVE.code());
        } catch (ResponseStatusException exception) {
            emitAuth(
                    "HUMAN_LOGIN",
                    AuthenticationEvents.Outcome.REJECTED,
                    "LOGIN_FAILED",
                    null,
                    exception.getStatusCode().value(),
                    "Browser JSON login rejected");
            throw exception;
        }
    }

    @PostMapping("/refresh")
    public BrowserSessionView refresh(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
            HttpServletRequest httpRequest,
            HttpServletResponse response) {
        requireAllowedOrigin(httpRequest);
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Browser refresh session is required");
        }
        writeCookies(response, tokens.refresh(refreshToken));
        return new BrowserSessionView(HumanBrowserSessionStatus.ACTIVE.code());
    }

    @PostMapping("/logout")
    public BrowserSessionView logout(
            @CookieValue(name = ACCESS_COOKIE, required = false) String accessToken,
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
            HttpServletRequest httpRequest,
            HttpServletResponse response) {
        requireAllowedOrigin(httpRequest);
        if (accessToken != null && !accessToken.isBlank()) {
            try {
                var context = tokens.validate(accessToken);
                tokens.revokeSession(context);
            } catch (ResponseStatusException ignored) {
                // An expired access cookie must not prevent logout through the refresh credential.
            }
        }
        tokens.revokeRefreshSession(
                refreshToken, HumanSessionAuditRepository.RevocationReason.USER_LOGOUT);
        clearCookies(response);
        emitAuth(
                "HUMAN_LOGOUT",
                AuthenticationEvents.Outcome.SUCCEEDED,
                "LOGOUT_OK",
                null,
                HttpStatus.OK.value(),
                "Browser logout completed");
        return new BrowserSessionView(HumanBrowserSessionStatus.SIGNED_OUT.code());
    }

    private void emitAuth(
            String operation,
            AuthenticationEvents.Outcome outcome,
            String reasonCode,
            java.util.UUID humanNodeId,
            Integer httpStatus,
            String diagnostic) {
        if (runtimeEvents == null) return;
        runtimeEvents.recordAuthEvent(
                CorrelationContext.current(),
                "AUTH",
                operation,
                outcome,
                reasonCode,
                humanNodeId,
                null,
                httpStatus);
    }

    private String safeReturnTo(String value) {
        if (value == null || value.isBlank()) return "/";
        try {
            URI uri = URI.create(value);
            if (uri.isAbsolute()
                    || uri.getRawAuthority() != null
                    || uri.getFragment() != null
                    || !OAUTH_AUTHORIZE_PATH.equals(uri.getPath())
                    || value.startsWith("//")
                    || value.contains("\\")) {
                throw new IllegalArgumentException("Unsafe return path");
            }
            return value;
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "return_to must be a local OAuth authorization path");
        }
    }

    private String escapeHtml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private void requireAllowedOrigin(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || origin.isBlank() || !allowedOrigins.contains(origin)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Browser request Origin is not allowed");
        }
    }

    private void writeCookies(HttpServletResponse response, HumanTokenService.TokenIssue issue) {
        response.addHeader(
                HttpHeaders.SET_COOKIE,
                cookie(ACCESS_COOKIE, issue.accessToken(), ACCESS_COOKIE_TTL, "/").toString());
        response.addHeader(
                HttpHeaders.SET_COOKIE,
                cookie(
                                REFRESH_COOKIE,
                                issue.refreshToken(),
                                REFRESH_COOKIE_TTL,
                                "/auth/human/browser")
                        .toString());
    }

    private void clearCookies(HttpServletResponse response) {
        response.addHeader(
                HttpHeaders.SET_COOKIE, cookie(ACCESS_COOKIE, "", Duration.ZERO, "/").toString());
        response.addHeader(
                HttpHeaders.SET_COOKIE,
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

    public record LoginRequest(
            @NotBlank String identifier,
            @NotBlank String password,
            @NotBlank String captchaChallengeId,
            @NotBlank String captchaAnswer) {}

    public record BrowserSessionView(String status) {}
}
