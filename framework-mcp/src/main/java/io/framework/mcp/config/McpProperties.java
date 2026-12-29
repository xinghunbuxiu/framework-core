package io.framework.mcp.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "framework.mcp")
public record McpProperties(
        @NotBlank String frameworkBaseUrl,
        @NotBlank String resourceUri,
        boolean allowPrivateHttp,
        @NotNull @Valid Security security) {
    public McpProperties {
        McpEndpointPolicy endpointPolicy = new McpEndpointPolicy(allowPrivateHttp);
        frameworkBaseUrl = endpointPolicy.requireCoreBaseUrl(frameworkBaseUrl);
        resourceUri = endpointPolicy.requireResourceUri(resourceUri);
        if (security == null)
            throw new IllegalArgumentException("MCP security configuration is required");
        for (String origin : security.allowedOrigins()) endpointPolicy.requireOrigin(origin);
    }

    public record Security(
            @NotEmpty List<String> allowedOrigins, @NotEmpty List<String> allowedHosts) {
        public Security {
            allowedOrigins = List.copyOf(allowedOrigins);
            allowedHosts = List.copyOf(allowedHosts);
            if (allowedHosts.stream()
                    .anyMatch(
                            host -> host.isBlank() || (host.contains("*") && !host.endsWith(":*"))))
                throw new IllegalArgumentException(
                        "MCP allowed hosts must be explicit hosts or an explicit wildcard port");
        }
    }
}
