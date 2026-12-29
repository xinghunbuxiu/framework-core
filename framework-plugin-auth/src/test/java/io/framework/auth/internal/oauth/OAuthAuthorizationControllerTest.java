package io.framework.auth.internal.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.human.HumanTokenService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

class OAuthAuthorizationControllerTest {
    private final HumanTokenService humanTokens = mock(HumanTokenService.class);
    private final OAuthAuthorizationService authorizations = mock(OAuthAuthorizationService.class);
    private final OAuthAuthorizationController controller =
            new OAuthAuthorizationController(
                    humanTokens, authorizations, "https://console.example");

    private final AuthenticatedContext human =
            new AuthenticatedContext(
                    null,
                    null,
                    UUID.randomUUID(),
                    Map.of("sessionId", UUID.randomUUID().toString()));

    @Test
    void expiredBrowserAccessRedirectsToContinueAndPreservesAuthorizationRequest() {
        when(humanTokens.validate("expired-access"))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/oauth/authorize");
        request.setQueryString("response_type=code&client_id=client-a&state=opaque");

        var result =
                controller.authorize(
                        "expired-access",
                        "code",
                        "client-a",
                        "https://client.example/callback",
                        "https://resource.example/mcp",
                        "mcp:tools",
                        "A".repeat(43),
                        "S256",
                        "opaque",
                        "text/html",
                        request);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        String location = result.getHeaders().getLocation().toString();
        assertThat(location).startsWith("/auth/human/browser/continue?return_to=");
        assertThat(location)
                .contains("response_type%3Dcode", "client_id%3Dclient-a", "state%3Dopaque");
        verifyNoInteractions(authorizations);
    }

    @Test
    void htmlConsentResponseSetsNoStoreAndRestrictiveSecurityHeaders() {
        when(humanTokens.validate("valid-access")).thenReturn(human);
        var pending =
                new OAuthAuthorizationService.PendingAuthorization(
                        UUID.randomUUID(),
                        "Trusted Client",
                        "https://resource.example/mcp",
                        List.of("mcp:tools"),
                        "https://client.example/callback",
                        "csrf-secret",
                        300);
        when(authorizations.begin(
                        eq(human),
                        eq("client-a"),
                        eq("https://client.example/callback"),
                        eq("https://resource.example/mcp"),
                        eq(List.of("mcp:tools")),
                        eq("A".repeat(43)),
                        eq("S256"),
                        eq("opaque")))
                .thenReturn(pending);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/oauth/authorize");
        request.setQueryString("response_type=code");
        var result =
                controller.authorize(
                        "valid-access",
                        "code",
                        "client-a",
                        "https://client.example/callback",
                        "https://resource.example/mcp",
                        "mcp:tools",
                        "A".repeat(43),
                        "S256",
                        "opaque",
                        "text/html",
                        request);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        assertThat(result.getHeaders().getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(result.getHeaders().getFirst("Content-Security-Policy"))
                .contains("default-src 'none'", "form-action 'self'", "frame-ancestors 'none'")
                .doesNotContain("script-src");
        assertThat(result.getBody().toString())
                .contains("Trusted Client", "csrf-secret", "name=\"approved\" value=\"true\"")
                .doesNotContain("onsubmit=", "onclick=");
    }

    @Test
    void authorizationDecisionRendersHtmlInsteadOfWhitelabelOnUnauthorized() {
        when(humanTokens.validate("missing"))
                .thenThrow(
                        new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED, "HUMAN browser session is required"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");

        var result = controller.decide("missing", UUID.randomUUID(), "csrf", true, request);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(result.getHeaders().getContentType().toString()).contains("text/html");
        assertThat(String.valueOf(result.getBody()))
                .contains("Authorization could not continue")
                .contains("HUMAN browser session is required");
        verifyNoInteractions(authorizations);
    }

    @Test
    void authorizationDecisionRequiresAllowedOriginBeforeValidatingSession() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://attacker.example");

        assertThatThrownBy(
                        () ->
                                controller.decide(
                                        "valid-access", UUID.randomUUID(), "csrf", true, request))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(humanTokens, authorizations);
    }

    @Test
    void htmlConsentEscapesAllUntrustedValues() {
        when(humanTokens.validate("valid-access")).thenReturn(human);
        var pending =
                new OAuthAuthorizationService.PendingAuthorization(
                        UUID.randomUUID(),
                        "<img src=x onerror=alert(1)>",
                        "https://resource.example/<script>alert(1)</script>",
                        List.of("<svg/onload=alert(1)>"),
                        "https://client.example/callback",
                        "\" autofocus onfocus=alert(1)",
                        300);
        when(authorizations.begin(
                        eq(human),
                        eq("client-a"),
                        eq("https://client.example/callback"),
                        eq("https://resource.example/mcp"),
                        eq(List.of("mcp:tools")),
                        eq("A".repeat(43)),
                        eq("S256"),
                        eq("opaque")))
                .thenReturn(pending);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/oauth/authorize");
        request.setQueryString("response_type=code");
        var result =
                controller.authorize(
                        "valid-access",
                        "code",
                        "client-a",
                        "https://client.example/callback",
                        "https://resource.example/mcp",
                        "mcp:tools",
                        "A".repeat(43),
                        "S256",
                        "opaque",
                        "text/html",
                        request);

        String html = result.getBody().toString();
        assertThat(html)
                .contains("&lt;img src=x onerror=alert(1)&gt;")
                .contains("&lt;script&gt;alert(1)&lt;/script&gt;")
                .contains("&lt;svg/onload=alert(1)&gt;")
                .contains("&quot; autofocus onfocus=alert(1)");
        assertThat(html).doesNotContain("<img", "<script>", "<svg");
    }

    @Test
    void authorizationDecisionUsesAuthenticatedHumanAndReturnsServiceRedirect() {
        UUID requestId = UUID.randomUUID();
        when(humanTokens.validate("valid-access")).thenReturn(human);
        when(authorizations.decide(human, requestId, "csrf-value", true))
                .thenReturn("https://client.example/callback?code=opaque&state=state-value");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        request.addHeader(HttpHeaders.ACCEPT, "application/json");

        var result = controller.decide("valid-access", requestId, "csrf-value", true, request);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.SEE_OTHER);
        assertThat(result.getHeaders().getLocation().toString())
                .isEqualTo("https://client.example/callback?code=opaque&state=state-value");
        verify(authorizations).decide(human, requestId, "csrf-value", true);
    }

    @Test
    void authorizationDecisionReturnsHtmlContinuePageForBrowserAccept() {
        UUID requestId = UUID.randomUUID();
        when(humanTokens.validate("valid-access")).thenReturn(human);
        when(authorizations.decide(human, requestId, "csrf-value", true))
                .thenReturn("https://client.example/callback?code=opaque&state=state-value");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        request.addHeader(HttpHeaders.ACCEPT, "text/html");

        var result = controller.decide("valid-access", requestId, "csrf-value", true, request);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(String.valueOf(result.getBody()))
                .contains("Authorization complete")
                .contains("https://client.example/callback?code=opaque&amp;state=state-value")
                .contains("http-equiv=\"refresh\"");
    }

    @Test
    void authorizeRejectsUnsupportedResponseTypeBeforeSessionLookup() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/oauth/authorize");
        request.setQueryString("response_type=token");

        assertThatThrownBy(
                        () ->
                                controller.authorize(
                                        "valid-access",
                                        "token",
                                        "client-a",
                                        "https://client.example/callback",
                                        "https://resource.example/mcp",
                                        "mcp:tools",
                                        "A".repeat(43),
                                        "S256",
                                        "opaque",
                                        "text/html",
                                        request))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));
        verifyNoInteractions(humanTokens, authorizations);
    }

    @Test
    void authorizationDecisionDenyReturnsAccessDeniedRedirectFromService() {
        UUID requestId = UUID.randomUUID();
        when(humanTokens.validate("valid-access")).thenReturn(human);
        when(authorizations.decide(human, requestId, "csrf-value", false))
                .thenReturn(
                        "https://client.example/callback?error=access_denied&state=state-value");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        request.addHeader(HttpHeaders.ACCEPT, "application/json");

        var result = controller.decide("valid-access", requestId, "csrf-value", false, request);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.SEE_OTHER);
        assertThat(result.getHeaders().getLocation().toString()).contains("error=access_denied");
        verify(authorizations).decide(human, requestId, "csrf-value", false);
    }
}
