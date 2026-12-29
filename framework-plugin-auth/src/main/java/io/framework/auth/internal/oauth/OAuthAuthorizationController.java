package io.framework.auth.internal.oauth;

import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.human.HumanBrowserSessionController;
import io.framework.auth.internal.human.HumanTokenService;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/oauth")
public class OAuthAuthorizationController {
    private final HumanTokenService humanTokens;
    private final OAuthAuthorizationService authorizations;
    private final Set<String> allowedOrigins;

    public OAuthAuthorizationController(
            HumanTokenService humanTokens,
            OAuthAuthorizationService authorizations,
            @Value("${framework.auth.browser.allowed-origins:}") String configuredOrigins) {
        this.humanTokens = humanTokens;
        this.authorizations = authorizations;
        this.allowedOrigins =
                Arrays.stream(configuredOrigins.split(","))
                        .map(String::trim)
                        .filter(value -> !value.isEmpty())
                        .collect(Collectors.toUnmodifiableSet());
    }

    @GetMapping("/authorize")
    public ResponseEntity<?> authorize(
            @CookieValue(name = HumanBrowserSessionController.ACCESS_COOKIE, required = false)
                    String accessToken,
            @RequestParam("response_type") String responseType,
            @RequestParam("client_id") String clientId,
            @RequestParam("redirect_uri") String redirectUri,
            @RequestParam("resource") String resourceUri,
            @RequestParam("scope") String scope,
            @RequestParam("code_challenge") String codeChallenge,
            @RequestParam("code_challenge_method") String codeChallengeMethod,
            @RequestParam("state") String state,
            @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept,
            HttpServletRequest servletRequest) {
        if (!OAuthCodes.RESPONSE_CODE.equals(responseType))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Only response_type=code is supported");
        AuthenticatedContext human;
        try {
            if (accessToken == null || accessToken.isBlank())
                throw new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "HUMAN browser session is required");
            human = humanTokens.validate(accessToken);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode() != HttpStatus.UNAUTHORIZED) throw exception;
            String returnTo =
                    servletRequest.getRequestURI() + "?" + servletRequest.getQueryString();
            String login =
                    UriComponentsBuilder.fromPath("/auth/human/browser/continue")
                            .queryParam("return_to", returnTo)
                            .build()
                            .encode()
                            .toUriString();
            return ResponseEntity.status(HttpStatus.FOUND)
                    .cacheControl(CacheControl.noStore())
                    .location(URI.create(login))
                    .<Object>build();
        }
        List<String> scopes =
                Arrays.stream(scope.trim().split("\\s+"))
                        .filter(value -> !value.isBlank())
                        .toList();
        var pending =
                authorizations.begin(
                        human,
                        clientId,
                        redirectUri,
                        resourceUri,
                        scopes,
                        codeChallenge,
                        codeChallengeMethod,
                        state);
        if (accept != null && accept.contains(MediaType.TEXT_HTML_VALUE)) {
            return ResponseEntity.ok()
                    .contentType(MediaType.TEXT_HTML)
                    .cacheControl(CacheControl.noStore())
                    .header("X-Frame-Options", "DENY")
                    .header(
                            "Content-Security-Policy",
                            "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'")
                    .body((Object) renderConsentPage(pending));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(pending);
    }

    @PostMapping("/authorize/decision")
    public ResponseEntity<?> decide(
            @CookieValue(name = HumanBrowserSessionController.ACCESS_COOKIE, required = false)
                    String accessToken,
            @RequestParam("request_id") java.util.UUID requestId,
            @RequestParam("csrf_token") String csrfToken,
            @RequestParam("approved") boolean approved,
            HttpServletRequest httpRequest) {
        requireAllowedOrigin(httpRequest);
        try {
            AuthenticatedContext human = humanTokens.validate(requireAccessToken(accessToken));
            String redirect = authorizations.decide(human, requestId, csrfToken, approved);
            String accept = httpRequest.getHeader(HttpHeaders.ACCEPT);
            // Browser form posts always prefer an HTML continue page: some clients show the bare
            // 302 decision URL in DevTools and appear stuck even when Location is correct.
            if (accept != null && accept.contains(MediaType.TEXT_HTML_VALUE)) {
                return ResponseEntity.ok()
                        .contentType(MediaType.TEXT_HTML)
                        .cacheControl(CacheControl.noStore())
                        .header("X-Frame-Options", "DENY")
                        .header(
                                "Content-Security-Policy",
                                "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'")
                        .body(renderRedirectContinuePage(redirect));
            }
            return ResponseEntity.status(HttpStatus.SEE_OTHER)
                    .cacheControl(CacheControl.noStore())
                    .location(URI.create(redirect))
                    .build();
        } catch (ResponseStatusException exception) {
            return decisionErrorResponse(exception.getStatusCode(), exception.getReason());
        }
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<String> missingDecisionParameter(
            MissingServletRequestParameterException exception) {
        return decisionErrorResponse(
                HttpStatus.BAD_REQUEST,
                "Authorization form was incomplete ("
                        + exception.getParameterName()
                        + "). Go back and click Approve or Deny once.");
    }

    private ResponseEntity<String> decisionErrorResponse(
            org.springframework.http.HttpStatusCode status, String reason) {
        HttpStatus httpStatus = HttpStatus.resolve(status.value());
        if (httpStatus == null) httpStatus = HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(httpStatus)
                .contentType(MediaType.TEXT_HTML)
                .cacheControl(CacheControl.noStore())
                .header("X-Frame-Options", "DENY")
                .header(
                        "Content-Security-Policy",
                        "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'")
                .body(renderDecisionErrorPage(reason));
    }

    private String requireAccessToken(String value) {
        if (value == null || value.isBlank())
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "HUMAN browser session is required");
        return value;
    }

    private void requireAllowedOrigin(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || origin.isBlank() || !allowedOrigins.contains(origin))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Browser request Origin is not allowed");
    }

    private String renderConsentPage(OAuthAuthorizationService.PendingAuthorization pending) {
        String scopes =
                pending.scopes().stream()
                        .map(this::escapeHtml)
                        .collect(java.util.stream.Collectors.joining(", "));
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width, initial-scale=1">
              <title>Authorize application</title>
              <style>
                body{font:16px system-ui,sans-serif;max-width:620px;margin:8vh auto;padding:24px;color:#202124}
                main{border:1px solid #dadce0;border-radius:12px;padding:28px}
                h1{font-size:24px} .muted{color:#5f6368;overflow-wrap:anywhere}
                .scope{padding:12px;background:#f5f6f7;border-radius:8px}
                form{display:flex;gap:12px;margin-top:24px}
                button{padding:10px 18px;border:0;border-radius:7px;cursor:pointer}
                button[value=true]{background:#1a73e8;color:white}
              </style>
            </head>
            <body><main>
              <h1>Authorize application</h1>
              <p><strong>%s</strong> is requesting access to your Framework account.</p>
              <p class="muted">Protected resource: %s</p>
              <p>Requested permissions:</p>
              <p class="scope">%s</p>
              <p class="muted">Only approve if you trust this application. You can revoke access later.</p>
              <form method="post" action="/oauth/authorize/decision">
                <input type="hidden" name="request_id" value="%s">
                <input type="hidden" name="csrf_token" value="%s">
                <button type="submit" name="approved" value="false">Deny</button>
                <button type="submit" name="approved" value="true">Approve</button>
              </form>
            </main></body></html>
            """
                .formatted(
                        escapeHtml(pending.clientName()),
                        escapeHtml(pending.resourceUri()),
                        scopes,
                        pending.requestId(),
                        escapeHtml(pending.csrfToken()));
    }

    private String renderRedirectContinuePage(String redirect) {
        String safe = escapeHtml(redirect);
        return """
            <!doctype html>
            <html lang="en"><head>
              <meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
              <meta http-equiv="refresh" content="0;url=%s">
              <title>Returning to application</title>
              <style>
                body{font:16px system-ui,sans-serif;max-width:560px;margin:10vh auto;padding:24px;color:#202124}
                main{border:1px solid #dadce0;border-radius:12px;padding:28px}
                a{color:#1a73e8}
                .muted{color:#5f6368;overflow-wrap:anywhere}
              </style>
            </head><body><main>
              <h1>Authorization complete</h1>
              <p>Returning to the application.</p>
              <p><a href="%s">Continue</a></p>
              <p class="muted">If nothing happens, click Continue.</p>
            </main></body></html>
            """
                .formatted(safe, safe);
    }

    private String renderDecisionErrorPage(String reason) {
        String message =
                reason == null || reason.isBlank()
                        ? "Authorization could not be completed."
                        : reason;
        return """
            <!doctype html>
            <html lang="en"><head>
              <meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
              <title>Authorization could not continue</title>
              <style>
                body{font:16px system-ui,sans-serif;max-width:560px;margin:10vh auto;padding:24px;color:#202124}
                main{border:1px solid #dadce0;border-radius:12px;padding:28px}
                .muted{color:#5f6368}
              </style>
            </head><body><main>
              <h1>Authorization could not continue</h1>
              <p>%s</p>
              <p class="muted">Return to the test console and click 「授权 MCP」 again.</p>
            </main></body></html>
            """
                .formatted(escapeHtml(message));
    }

    private String escapeHtml(String value) {
        return value == null
                ? ""
                : value.replace("&", "&amp;")
                        .replace("<", "&lt;")
                        .replace(">", "&gt;")
                        .replace("\"", "&quot;")
                        .replace("'", "&#39;");
    }
}
