package io.framework.auth.internal.human;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;

class HumanBrowserSessionControllerTest {
    private static final UUID CHALLENGE_ID =
            UUID.fromString("00000000-0000-0000-0000-000000000123");
    private final HumanInteractiveLoginService interactiveLogin =
            mock(HumanInteractiveLoginService.class);
    private final HumanLoginCaptchaService loginCaptcha = mock(HumanLoginCaptchaService.class);
    private final HumanTokenService tokens = mock(HumanTokenService.class);
    private final HumanBrowserSessionController controller =
            new HumanBrowserSessionController(
                    interactiveLogin, loginCaptcha, tokens, "https://console.example", true);

    @BeforeEach
    void setUp() {
        when(loginCaptcha.issue())
                .thenReturn(
                        new HumanLoginCaptchaService.Challenge(
                                CHALLENGE_ID,
                                "data:image/svg+xml;base64,PHN2Zy8+",
                                OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5)));
    }

    @Test
    void loginRequiresAnExplicitAllowedOrigin() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(
                        () ->
                                controller.login(
                                        new HumanBrowserSessionController.LoginRequest(
                                                "admin",
                                                "password",
                                                CHALLENGE_ID.toString(),
                                                "ABCDE"),
                                        request,
                                        response))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(interactiveLogin, tokens);
    }

    @Test
    void loginWritesHttpOnlySecureSameSiteCookiesWithoutReturningTokens() {
        var principal =
                new io.framework.api.auth.HumanPrincipal(
                        java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), 1L, 1L);
        var issue =
                new HumanTokenService.TokenIssue(
                        "access-value",
                        "Bearer",
                        300,
                        java.util.UUID.randomUUID(),
                        "refresh-value");
        when(interactiveLogin.authenticate("admin", "password", CHALLENGE_ID.toString(), "ABCDE"))
                .thenReturn(principal);
        when(tokens.issue(principal)).thenReturn(issue);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        var result =
                controller.login(
                        new HumanBrowserSessionController.LoginRequest(
                                "admin", "password", CHALLENGE_ID.toString(), "ABCDE"),
                        request,
                        response);

        assertThat(result.status()).isEqualTo("ACTIVE");
        assertThat(result.toString()).doesNotContain("access-value", "refresh-value");
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(2);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .anySatisfy(
                        value ->
                                assertThat(value.toString())
                                        .contains(
                                                "fw_human_access=access-value",
                                                "Path=/",
                                                "Max-Age=300",
                                                "HttpOnly",
                                                "Secure",
                                                "SameSite=Lax")
                                        .doesNotContain("fw_human_refresh=access-value"));
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .anySatisfy(
                        value ->
                                assertThat(value.toString())
                                        .contains(
                                                "fw_human_refresh=refresh-value",
                                                "Path=/auth/human/browser",
                                                "Max-Age=2592000",
                                                "HttpOnly",
                                                "Secure",
                                                "SameSite=Lax"));
        assertThat(
                        new String(
                                response.getContentAsByteArray(),
                                java.nio.charset.StandardCharsets.UTF_8))
                .doesNotContain("access-value", "refresh-value");
    }

    @Test
    void formLoginRequiresAllowedOriginRedirectsLocallyAndWritesCookies() {
        var principal =
                new io.framework.api.auth.HumanPrincipal(
                        java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), 1L, 1L);
        var issue =
                new HumanTokenService.TokenIssue(
                        "form-access", "Bearer", 300, java.util.UUID.randomUUID(), "form-refresh");
        when(interactiveLogin.authenticate("admin", "password", CHALLENGE_ID.toString(), "ABCDE"))
                .thenReturn(principal);
        when(tokens.issue(principal)).thenReturn(issue);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        var result =
                controller.browserLogin(
                        "admin",
                        "password",
                        CHALLENGE_ID.toString(),
                        "ABCDE",
                        "/oauth/authorize?client_id=client-a",
                        "previous-refresh",
                        request,
                        response);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        assertThat(result.getHeaders().getLocation().toString())
                .isEqualTo("/oauth/authorize?client_id=client-a");
        verify(tokens)
                .revokeRefreshSession(
                        "previous-refresh",
                        HumanSessionAuditRepository.RevocationReason.SESSION_REPLACED);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .anySatisfy(
                        value ->
                                assertThat(value.toString())
                                        .contains(
                                                "fw_human_access=form-access",
                                                "Max-Age=300",
                                                "HttpOnly",
                                                "Secure",
                                                "SameSite=Lax"))
                .anySatisfy(
                        value ->
                                assertThat(value.toString())
                                        .contains(
                                                "fw_human_refresh=form-refresh",
                                                "Path=/auth/human/browser",
                                                "Max-Age=2592000",
                                                "HttpOnly",
                                                "Secure",
                                                "SameSite=Lax"));
    }

    @Test
    void formLoginRejectsDisallowedOriginWithoutIssuingSession() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://attacker.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(
                        () ->
                                controller.browserLogin(
                                        "admin",
                                        "password",
                                        CHALLENGE_ID.toString(),
                                        "ABCDE",
                                        "/oauth/authorize",
                                        null,
                                        request,
                                        response))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(interactiveLogin, tokens);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
    }

    @Test
    void formLoginRendersHtmlErrorInsteadOfWhitelabelOnUnauthorized() {
        when(interactiveLogin.authenticate("admin", "bad", CHALLENGE_ID.toString(), "ABCDE"))
                .thenThrow(
                        new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED, "Invalid human credentials"));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        var result =
                controller.browserLogin(
                        "admin",
                        "bad",
                        CHALLENGE_ID.toString(),
                        "ABCDE",
                        "/oauth/authorize?client_id=client-a",
                        null,
                        request,
                        response);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(result.getHeaders().getContentType().toString()).contains("text/html");
        assertThat(String.valueOf(result.getBody()))
                .contains("Invalid account or password")
                .contains("name=\"return_to\"")
                .contains("name=\"captcha_challenge_id\"")
                .contains("/oauth/authorize?client_id=client-a");
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        verifyNoInteractions(tokens);
    }

    @Test
    void loginPageEscapesAcceptedReturnToAndRejectsMarkupInjectionPaths() {
        var result = controller.loginPage("/oauth/authorize?client_id=client-a&state=o'k&amp=1");

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        assertThat(result.getBody())
                .contains("name=\"return_to\"")
                .contains("name=\"captcha_challenge_id\"")
                .contains("name=\"captcha_answer\"")
                .contains("/oauth/authorize?client_id=client-a&amp;state=o&#39;k&amp;amp=1")
                .doesNotContain("state=o'k&amp=1");
        assertThat(result.getHeaders().getFirst("Content-Security-Policy"))
                .contains(
                        "default-src 'none'",
                        "script-src 'unsafe-inline'",
                        "img-src data:",
                        "form-action 'self'",
                        "frame-ancestors 'none'");
        assertThat(result.getHeaders().getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(result.getBody()).contains("onsubmit=");

        // Angle brackets and quotes make the return_to illegal under URI parsing; reject closed.
        assertThatThrownBy(
                        () ->
                                controller.loginPage(
                                        "/oauth/authorize?client_id=\"><script>alert(1)</script>"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void logoutRevokesRefreshSessionEvenWhenAccessCookieHasExpired() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(tokens.validate("expired-access"))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));

        var result = controller.logout("expired-access", "refresh-value", request, response);

        assertThat(result.status()).isEqualTo("SIGNED_OUT");
        verify(tokens)
                .revokeRefreshSession(
                        "refresh-value", HumanSessionAuditRepository.RevocationReason.USER_LOGOUT);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(2);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .allSatisfy(value -> assertThat(value.toString()).contains("Max-Age=0"));
    }

    @Test
    void loginPagePreservesOnlyLocalOAuthAuthorizationReturnPath() {
        var result = controller.loginPage("/oauth/authorize?client_id=client-a&state=opaque");

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        assertThat(result.getBody())
                .contains("name=\"return_to\"")
                .contains("/oauth/authorize?client_id=client-a&amp;state=opaque")
                .contains("/oauth/authorize?client_id=client-a&amp;state=opaque");
        assertThat(result.getHeaders().getFirst("Content-Security-Policy"))
                .contains("default-src 'none'", "form-action 'self'", "frame-ancestors 'none'");
        assertThat(result.getHeaders().getFirst("X-Frame-Options")).isEqualTo("DENY");
    }

    @Test
    void loginPageRejectsExternalAndNonAuthorizationReturnPaths() {
        assertThatThrownBy(() -> controller.loginPage("https://attacker.example/"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> controller.loginPage("/somewhere-else"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> controller.loginPage("//attacker.example/oauth/authorize"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void continuePageOffersRefreshWithoutExposingRefreshCredential() {
        var result =
                controller.continuePage("refresh-secret", "/oauth/authorize?client_id=client-a");

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        assertThat(result.getHeaders().getFirst("Content-Security-Policy"))
                .contains("default-src 'none'", "form-action 'self'", "frame-ancestors 'none'");
        assertThat(result.getHeaders().getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(result.getBody())
                .contains("Continue your session")
                .contains("name=\"return_to\"")
                .contains("/oauth/authorize?client_id=client-a")
                .doesNotContain("refresh-secret");
    }

    @Test
    void continuePageWithoutRefreshCookieRedirectsToLoginWithSafeReturnTo() {
        var result = controller.continuePage(null, "/oauth/authorize?client_id=client-a");

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        assertThat(result.getHeaders().getLocation().toString())
                .startsWith("/auth/human/browser/login?")
                .contains("return_to=")
                .contains("oauth");
    }

    @Test
    void continuePageRejectsExternalReturnTo() {
        assertThatThrownBy(
                        () ->
                                controller.continuePage(
                                        "refresh-secret", "https://attacker.example/"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void continueSessionRotatesBrowserTokensAndReturnsToLocalAuthorization() {
        var issue =
                new HumanTokenService.TokenIssue(
                        "new-access", "Bearer", 300, java.util.UUID.randomUUID(), "new-refresh");
        when(tokens.refresh("old-refresh")).thenReturn(issue);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        var result =
                controller.continueSession(
                        "old-refresh", "/oauth/authorize?client_id=client-a", request, response);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        assertThat(result.getHeaders().getLocation().toString())
                .isEqualTo("/oauth/authorize?client_id=client-a");
        verify(tokens).refresh("old-refresh");
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .anySatisfy(
                        value ->
                                assertThat(value.toString())
                                        .contains(
                                                "fw_human_access=new-access",
                                                "Max-Age=300",
                                                "HttpOnly",
                                                "Secure",
                                                "SameSite=Lax"));
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .anySatisfy(
                        value ->
                                assertThat(value.toString())
                                        .contains(
                                                "fw_human_refresh=new-refresh",
                                                "Path=/auth/human/browser",
                                                "Max-Age=2592000",
                                                "HttpOnly",
                                                "Secure",
                                                "SameSite=Lax"));
    }

    @Test
    void continueSessionWithoutRefreshCookieRedirectsToLogin() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        var result =
                controller.continueSession(
                        " ", "/oauth/authorize?client_id=client-a", request, response);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(result.getHeaders().getLocation().toString())
                .startsWith("/auth/human/browser/login?");
        verifyNoInteractions(tokens);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
    }

    @Test
    void continueSessionClearsCookiesAndRedirectsToLoginWhenRefreshFails() {
        when(tokens.refresh("stale-refresh"))
                .thenThrow(
                        new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED, "Invalid or expired HUMAN refresh token"));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        var result =
                controller.continueSession(
                        "stale-refresh", "/oauth/authorize?client_id=client-a", request, response);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(result.getHeaders().getLocation().toString())
                .startsWith("/auth/human/browser/login?");
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(2);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .allSatisfy(value -> assertThat(value.toString()).contains("Max-Age=0"));
    }

    @Test
    void continueSessionRejectsMaliciousReturnToEvenWhenRefreshWouldSucceed() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(
                        () ->
                                controller.continueSession(
                                        "old-refresh",
                                        "https://attacker.example/steal",
                                        request,
                                        response))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));
        verifyNoInteractions(tokens);
    }

    @Test
    void continueSessionRejectsCrossOriginRefreshRequests() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://attacker.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(
                        () ->
                                controller.continueSession(
                                        "old-refresh", "/oauth/authorize", request, response))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(tokens);
    }

    @Test
    void logoutWithValidAccessRevokesSessionAndRefreshAndClearsCookies() {
        java.util.UUID sessionId = java.util.UUID.randomUUID();
        var context =
                new io.framework.api.security.AuthenticatedContext(
                        null,
                        null,
                        java.util.UUID.randomUUID(),
                        java.util.Map.of("sessionId", sessionId.toString()));
        when(tokens.validate("live-access")).thenReturn(context);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        var result = controller.logout("live-access", "refresh-value", request, response);

        assertThat(result.status()).isEqualTo("SIGNED_OUT");
        verify(tokens).validate("live-access");
        verify(tokens).revokeSession(context);
        verify(tokens)
                .revokeRefreshSession(
                        "refresh-value", HumanSessionAuditRepository.RevocationReason.USER_LOGOUT);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(2);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .allSatisfy(
                        value ->
                                assertThat(value.toString())
                                        .contains("Max-Age=0", "HttpOnly", "Secure"));
    }

    @Test
    void logoutIsIdempotentWhenBothCookiesAreAlreadyAbsent() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        var result = controller.logout(null, null, request, response);

        assertThat(result.status()).isEqualTo("SIGNED_OUT");
        verify(tokens)
                .revokeRefreshSession(
                        null, HumanSessionAuditRepository.RevocationReason.USER_LOGOUT);
        verify(tokens, never()).validate(anyString());
        verify(tokens, never())
                .revokeSession(any(io.framework.api.security.AuthenticatedContext.class));
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(2);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .allSatisfy(value -> assertThat(value.toString()).contains("Max-Age=0"));
    }

    @Test
    void logoutRejectsDisallowedOriginWithoutMutatingSession() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://attacker.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(
                        () -> controller.logout("live-access", "refresh-value", request, response))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(tokens);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
    }
}
