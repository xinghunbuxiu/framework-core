package io.framework.mcp.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.framework.mcp.config.McpProperties;
import java.util.List;
import org.junit.jupiter.api.Test;

class McpOAuthProtectedResourceControllerTest {
    @Test
    void publishesResourceMetadataFromTheMcpOrigin() {
        var properties =
                new McpProperties(
                        "https://core.example.test",
                        "https://mcp.example.test/mcp",
                        false,
                        new McpProperties.Security(
                                List.of("https://studio.example.test"),
                                List.of("mcp.example.test")));
        var response = new McpOAuthProtectedResourceController(properties).metadata();

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().resource()).isEqualTo("https://mcp.example.test/mcp");
        assertThat(response.getBody().authorizationServers())
                .containsExactly("https://core.example.test");
        assertThat(response.getBody().scopesSupported()).containsExactly("mcp:tools");
        assertThat(response.getHeaders().getCacheControl()).contains("max-age=300");
    }
}
