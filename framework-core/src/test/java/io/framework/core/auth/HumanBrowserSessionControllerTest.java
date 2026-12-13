package io.framework.core.auth;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class HumanBrowserSessionControllerTest {
    private final HumanIdentityService identities = mock(HumanIdentityService.class);
    private final HumanTokenService tokens = mock(HumanTokenService.class);
    private final HumanBrowserSessionController controller =
        new HumanBrowserSessionController(identities, tokens, "https://console.example", true);

    @Test
    void loginRequiresAnExplicitAllowedOrigin() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> controller.login(
            new HumanBrowserSessionController.LoginRequest("admin", "password"), request, response))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> assertThat(((ResponseStatusException) exception).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(identities, tokens);
    }

    @Test
    void loginWritesHttpOnlySecureSameSiteCookiesWithoutReturningTokens() {
        var principal = new HumanCredentialDtos.HumanPrincipal(
            java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), 1L, 1L);
        var issue = new HumanTokenService.TokenIssue(
            "access-value", "Bearer", 300, java.util.UUID.randomUUID(), "refresh-value");
        when(identities.authenticatePassword("admin", "password")).thenReturn(principal);
        when(tokens.issue(principal)).thenReturn(issue);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, "https://console.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        var result = controller.login(
            new HumanBrowserSessionController.LoginRequest("admin", "password"), request, response);

        assertThat(result.status()).isEqualTo("ACTIVE");
        assertThat(response.getContentAsString()).doesNotContain("access-value", "refresh-value");
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(2);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
            .anySatisfy(value -> assertThat(value.toString())
                .contains("fw_human_access=access-value", "Path=/", "HttpOnly", "Secure", "SameSite=Lax"));
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
            .anySatisfy(value -> assertThat(value.toString())
                .contains("fw_human_refresh=refresh-value", "Path=/auth/human/browser",
                    "HttpOnly", "Secure", "SameSite=Lax"));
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
        verify(tokens).revokeRefreshSession("refresh-value");
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(2);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
            .allSatisfy(value -> assertThat(value.toString()).contains("Max-Age=0"));
    }
}
