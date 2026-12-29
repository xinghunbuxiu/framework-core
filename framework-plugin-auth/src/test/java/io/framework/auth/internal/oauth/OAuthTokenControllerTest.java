package io.framework.auth.internal.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

class OAuthTokenControllerTest {
    @Test
    void rfc7009RevocationReturnsNoStoreAndDelegatesClientTokenHint() {
        OAuthTokenService tokens = mock(OAuthTokenService.class);
        OAuthAuthorizationCodeExchangeCoordinator exchanges =
                mock(OAuthAuthorizationCodeExchangeCoordinator.class);
        OAuthTokenController controller = new OAuthTokenController(tokens, exchanges);

        var result =
                controller.revoke(
                        "opaque-bearer-value", "client-a", "refresh_token", "Basic client-auth");

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        assertThat(result.getHeaders().getFirst(HttpHeaders.PRAGMA)).isEqualTo("no-cache");
        assertThat(result.getBody()).isNull();
        verify(tokens)
                .revoke(
                        new OAuthTokenService.TokenRevocationRequest(
                                "client-a", "opaque-bearer-value", "refresh_token"),
                        "Basic client-auth");
        verifyNoInteractions(exchanges);
    }
}
