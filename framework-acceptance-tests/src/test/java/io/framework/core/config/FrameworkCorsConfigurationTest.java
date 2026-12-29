package io.framework.core.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.security.FrameworkEndpointPolicy;
import org.junit.jupiter.api.Test;

class FrameworkCorsConfigurationTest {
    private static final FrameworkEndpointPolicy HTTPS_ONLY = new FrameworkEndpointPolicy(false);

    @Test
    void acceptsExplicitHttpsOriginsAndLocalDevelopmentOrigin() {
        assertThatNoException()
                .isThrownBy(
                        () ->
                                new FrameworkCorsConfiguration(
                                        "https://console.example.test,http://localhost:3000",
                                        "",
                                        HTTPS_ONLY));
    }

    @Test
    void includesIssuerOriginSoCoreHostedBrowserFormsAreNotRejected() {
        var cors =
                new FrameworkCorsConfiguration(
                        "https://console.example.test",
                        "https://test.example.test/ignored-path",
                        HTTPS_ONLY);
        assertThat(cors.allowedOrigins())
                .containsExactly("https://console.example.test", "https://test.example.test");
    }

    @Test
    void rejectsWildcardOrigins() {
        assertThatThrownBy(() -> new FrameworkCorsConfiguration("*", "", HTTPS_ONLY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsRemoteHttpOrigins() {
        assertThatThrownBy(
                        () ->
                                new FrameworkCorsConfiguration(
                                        "http://console.example.test", "", HTTPS_ONLY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsPrivateHttpOriginOnlyForExplicitTestPolicy() {
        assertThatNoException()
                .isThrownBy(
                        () ->
                                new FrameworkCorsConfiguration(
                                        "http://192.168.32.151",
                                        "http://192.168.32.151:18088",
                                        new FrameworkEndpointPolicy(true)));
    }
}
