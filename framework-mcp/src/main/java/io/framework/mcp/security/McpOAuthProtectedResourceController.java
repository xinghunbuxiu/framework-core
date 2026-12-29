package io.framework.mcp.security;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.framework.mcp.config.McpProperties;
import java.time.Duration;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** RFC 9728 metadata must be served by the MCP resource origin itself. */
@RestController
public class McpOAuthProtectedResourceController {
    private static final String MCP_SCOPE = "mcp:tools";
    private final Metadata metadata;

    public McpOAuthProtectedResourceController(McpProperties properties) {
        this.metadata =
                new Metadata(
                        properties.resourceUri(),
                        List.of(properties.frameworkBaseUrl()),
                        List.of(MCP_SCOPE),
                        List.of("header"));
    }

    @GetMapping({
        "/.well-known/oauth-protected-resource",
        "/.well-known/oauth-protected-resource/**"
    })
    public ResponseEntity<Metadata> metadata() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)))
                .body(metadata);
    }

    public record Metadata(
            String resource,
            @JsonProperty("authorization_servers") List<String> authorizationServers,
            @JsonProperty("scopes_supported") List<String> scopesSupported,
            @JsonProperty("bearer_methods_supported") List<String> bearerMethodsSupported) {
        public Metadata {
            authorizationServers = List.copyOf(authorizationServers);
            scopesSupported = List.copyOf(scopesSupported);
            bearerMethodsSupported = List.copyOf(bearerMethodsSupported);
        }
    }
}
