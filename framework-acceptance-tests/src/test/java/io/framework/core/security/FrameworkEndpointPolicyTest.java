package io.framework.core.security;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.security.FrameworkEndpointPolicy;
import org.junit.jupiter.api.Test;

class FrameworkEndpointPolicyTest {
    @Test
    void acceptsRfc1918HttpOnlyWhenExplicitlyEnabled() {
        FrameworkEndpointPolicy enabled = new FrameworkEndpointPolicy(true);

        assertThatNoException().isThrownBy(() -> enabled.requireResourceUri("http://10.1.2.3/mcp"));
        assertThatNoException()
                .isThrownBy(() -> enabled.requireResourceUri("http://172.31.2.3/mcp"));
        assertThatNoException()
                .isThrownBy(() -> enabled.requireResourceUri("http://192.168.32.151/mcp"));
        assertThatThrownBy(
                        () ->
                                new FrameworkEndpointPolicy(false)
                                        .requireResourceUri("http://192.168.32.151/mcp"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsPublicOrHostnameHttpEvenWhenPrivateHttpIsEnabled() {
        FrameworkEndpointPolicy enabled = new FrameworkEndpointPolicy(true);

        assertThatThrownBy(() -> enabled.requireResourceUri("http://8.8.8.8/mcp"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> enabled.requireResourceUri("http://framework.internal/mcp"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> enabled.requireResourceUri("http://user@192.168.32.151/mcp"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () -> enabled.requireResourceUri("http://192.168.32.151/mcp?source=test"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
