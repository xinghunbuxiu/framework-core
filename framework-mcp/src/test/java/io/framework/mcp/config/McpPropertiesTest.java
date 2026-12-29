package io.framework.mcp.config;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class McpPropertiesTest {
    @Test
    void acceptsHttpsCoreAndExplicitHttpsOrigin() {
        assertThatNoException()
                .isThrownBy(
                        () ->
                                new McpProperties(
                                        "https://framework.example.test",
                                        "https://mcp.example.test/mcp",
                                        false,
                                        new McpProperties.Security(
                                                List.of("https://console.example.test"),
                                                List.of("mcp.example.test"))));
    }

    @Test
    void allowsHttpCoreOnlyOnLocalhost() {
        assertThatNoException()
                .isThrownBy(
                        () ->
                                new McpProperties(
                                        "http://localhost:8080",
                                        "http://localhost:8081/mcp",
                                        false,
                                        new McpProperties.Security(
                                                List.of("http://localhost:3000"),
                                                List.of("localhost:*"))));
    }

    @Test
    void rejectsRemoteHttpCoreUrl() {
        assertThatThrownBy(
                        () ->
                                new McpProperties(
                                        "http://framework.example.test",
                                        "https://mcp.example.test/mcp",
                                        false,
                                        new McpProperties.Security(
                                                List.of("https://console.example.test"),
                                                List.of("mcp.example.test"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsWildcardOrigins() {
        assertThatThrownBy(
                        () ->
                                new McpProperties(
                                        "https://framework.example.test",
                                        "https://mcp.example.test/mcp",
                                        false,
                                        new McpProperties.Security(
                                                List.of("*"), List.of("mcp.example.test"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsPrivateHttpOnlyWhenExplicitlyEnabled() {
        assertThatNoException()
                .isThrownBy(
                        () ->
                                new McpProperties(
                                        "http://192.168.32.151:18088",
                                        "http://192.168.32.151:18089/mcp",
                                        true,
                                        new McpProperties.Security(
                                                List.of("http://192.168.32.151"),
                                                List.of("192.168.32.151:18089"))));

        assertThatThrownBy(
                        () ->
                                new McpProperties(
                                        "http://192.168.32.151:18088",
                                        "http://192.168.32.151:18089/mcp",
                                        false,
                                        new McpProperties.Security(
                                                List.of("https://console.example.test"),
                                                List.of("192.168.32.151:18089"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsPublicOrHostnameHttpWhenPrivateHttpIsEnabled() {
        assertThatThrownBy(
                        () ->
                                new McpProperties(
                                        "http://8.8.8.8",
                                        "http://192.168.32.151:18089/mcp",
                                        true,
                                        new McpProperties.Security(
                                                List.of("http://192.168.32.151"),
                                                List.of("192.168.32.151:18089"))))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(
                        () ->
                                new McpProperties(
                                        "http://framework-core-preprod:8080",
                                        "http://192.168.32.151:18089/mcp",
                                        true,
                                        new McpProperties.Security(
                                                List.of("http://192.168.32.151"),
                                                List.of("192.168.32.151:18089"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
