package io.framework.core.auth.oauth;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthDiscoveryControllerTest {
    @Test
    void publishesCanonicalAuthorizationServerAndResourceMetadata() {
        var controller = new OAuthDiscoveryController(
            "https://auth.example.test/",
            "https://mcp.example.test/mcp/");

        var authorization = controller.authorizationServerMetadata().getBody();
        var resource = controller.protectedResourceMetadata().getBody();

        assertThat(authorization.issuer()).isEqualTo("https://auth.example.test");
        assertThat(authorization.authorizationEndpoint())
            .isEqualTo("https://auth.example.test/oauth/authorize");
        assertThat(authorization.tokenEndpoint()).isEqualTo("https://auth.example.test/oauth/token");
        assertThat(authorization.revocationEndpoint()).isEqualTo("https://auth.example.test/oauth/revoke");
        assertThat(authorization.revocationEndpointAuthMethodsSupported())
            .containsExactly("none", "client_secret_basic");
        assertThat(authorization.codeChallengeMethodsSupported()).containsExactly("S256");
        assertThat(resource.resource()).isEqualTo("https://mcp.example.test/mcp");
        assertThat(resource.authorizationServers()).containsExactly("https://auth.example.test");
        assertThat(resource.scopesSupported()).containsExactly("mcp:tools");
    }

    @Test
    void refusesToPublishIncompleteMetadata() {
        var controller = new OAuthDiscoveryController("", "");
        assertThatThrownBy(controller::authorizationServerMetadata)
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> assertThat(((ResponseStatusException) exception).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(controller::protectedResourceMetadata)
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> assertThat(((ResponseStatusException) exception).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void rejectsNonHttpsRemoteIssuerAndResource() {
        assertThatThrownBy(() -> new OAuthDiscoveryController(
            "http://auth.example.test", "https://mcp.example.test/mcp"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OAuthDiscoveryController(
            "https://auth.example.test", "http://mcp.example.test/mcp"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
