package io.framework.auth.internal.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.security.FrameworkEndpointPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class OAuthDiscoveryControllerTest {
    private static final FrameworkEndpointPolicy HTTPS_ONLY = new FrameworkEndpointPolicy(false);
    private static final OAuthDynamicClientRegistrationProperties DCR_DISABLED = dcr(false);

    @Test
    void publishesCanonicalAuthorizationServerAndResourceMetadata() {
        var controller =
                new OAuthDiscoveryController(
                        "https://auth.example.test/",
                        "https://mcp.example.test/mcp/",
                        HTTPS_ONLY,
                        DCR_DISABLED);

        var authorization = controller.authorizationServerMetadata().getBody();
        var resource = controller.protectedResourceMetadata().getBody();

        assertThat(authorization.issuer()).isEqualTo("https://auth.example.test");
        assertThat(authorization.authorizationEndpoint())
                .isEqualTo("https://auth.example.test/oauth/authorize");
        assertThat(authorization.tokenEndpoint())
                .isEqualTo("https://auth.example.test/oauth/token");
        assertThat(authorization.revocationEndpoint())
                .isEqualTo("https://auth.example.test/oauth/revoke");
        assertThat(authorization.revocationEndpointAuthMethodsSupported())
                .containsExactly("none", "client_secret_basic");
        assertThat(authorization.codeChallengeMethodsSupported()).containsExactly("S256");
        assertThat(resource.resource()).isEqualTo("https://mcp.example.test/mcp");
        assertThat(resource.authorizationServers()).containsExactly("https://auth.example.test");
        assertThat(resource.scopesSupported()).containsExactly("mcp:tools");
    }

    @Test
    void refusesToPublishIncompleteMetadata() {
        var controller = new OAuthDiscoveryController("", "", HTTPS_ONLY, DCR_DISABLED);
        assertThatThrownBy(controller::authorizationServerMetadata)
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(controller::protectedResourceMetadata)
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void rejectsNonHttpsRemoteIssuerAndResource() {
        assertThatThrownBy(
                        () ->
                                new OAuthDiscoveryController(
                                        "http://auth.example.test",
                                        "https://mcp.example.test/mcp",
                                        HTTPS_ONLY,
                                        DCR_DISABLED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new OAuthDiscoveryController(
                                        "https://auth.example.test",
                                        "http://mcp.example.test/mcp",
                                        HTTPS_ONLY,
                                        DCR_DISABLED))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void publishesPrivateHttpMetadataOnlyWhenTestPolicyIsExplicitlyEnabled() {
        var controller =
                new OAuthDiscoveryController(
                        "http://192.168.32.151:18088/",
                        "http://192.168.32.151:18089/mcp/",
                        new FrameworkEndpointPolicy(true),
                        DCR_DISABLED);

        assertThat(controller.authorizationServerMetadata().getBody().issuer())
                .isEqualTo("http://192.168.32.151:18088");
        assertThat(controller.protectedResourceMetadata().getBody().resource())
                .isEqualTo("http://192.168.32.151:18089/mcp");
    }

    @Test
    void publishesRegistrationEndpointOnlyWhenExplicitlyEnabled() {
        var disabled =
                new OAuthDiscoveryController(
                        "https://auth.example.test",
                        "https://mcp.example.test/mcp",
                        HTTPS_ONLY,
                        DCR_DISABLED);
        var enabled =
                new OAuthDiscoveryController(
                        "https://auth.example.test",
                        "https://mcp.example.test/mcp",
                        HTTPS_ONLY,
                        dcr(true));

        assertThat(disabled.authorizationServerMetadata().getBody().registrationEndpoint())
                .isNull();
        assertThat(enabled.authorizationServerMetadata().getBody().registrationEndpoint())
                .isEqualTo("https://auth.example.test/register");
    }

    private static OAuthDynamicClientRegistrationProperties dcr(boolean enabled) {
        var properties = new OAuthDynamicClientRegistrationProperties();
        properties.setEnabled(enabled);
        return properties;
    }
}
