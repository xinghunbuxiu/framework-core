package io.framework.core.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FrameworkCorsConfigurationTest {
    @Test
    void acceptsExplicitHttpsOriginsAndLocalDevelopmentOrigin() {
        assertThatNoException().isThrownBy(() ->
            new FrameworkCorsConfiguration("https://console.example.test,http://localhost:3000"));
    }

    @Test
    void rejectsWildcardOrigins() {
        assertThatThrownBy(() -> new FrameworkCorsConfiguration("*"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsRemoteHttpOrigins() {
        assertThatThrownBy(() -> new FrameworkCorsConfiguration("http://console.example.test"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
