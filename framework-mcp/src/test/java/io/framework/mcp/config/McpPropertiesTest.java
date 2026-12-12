package io.framework.mcp.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpPropertiesTest {
    @Test
    void acceptsHttpsCoreAndExplicitHttpsOrigin() {
        assertThatNoException().isThrownBy(() -> new McpProperties(
            "https://framework.example.test",
            new McpProperties.Security(
                List.of("https://console.example.test"),
                List.of("mcp.example.test"))));
    }

    @Test
    void allowsHttpCoreOnlyOnLocalhost() {
        assertThatNoException().isThrownBy(() -> new McpProperties(
            "http://localhost:8080",
            new McpProperties.Security(
                List.of("http://localhost:3000"),
                List.of("localhost:*"))));
    }

    @Test
    void rejectsRemoteHttpCoreUrl() {
        assertThatThrownBy(() -> new McpProperties(
            "http://framework.example.test",
            new McpProperties.Security(
                List.of("https://console.example.test"),
                List.of("mcp.example.test"))))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsWildcardOrigins() {
        assertThatThrownBy(() -> new McpProperties.Security(
            List.of("*"), List.of("mcp.example.test")))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
