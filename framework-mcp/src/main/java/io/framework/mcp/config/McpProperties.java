package io.framework.mcp.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.List;

@Validated
@ConfigurationProperties(prefix = "framework.mcp")
public record McpProperties(
    @NotBlank String frameworkBaseUrl,
    @NotNull @Valid Security security
) {
    public record Security(
        @NotEmpty List<String> allowedOrigins,
        @NotEmpty List<String> allowedHosts
    ) {
        public Security {
            allowedOrigins = List.copyOf(allowedOrigins);
            allowedHosts = List.copyOf(allowedHosts);
            if (allowedOrigins.stream().anyMatch(origin -> origin.isBlank() || origin.contains("*")))
                throw new IllegalArgumentException("MCP allowed origins must be explicit origins; wildcard origins are forbidden");
            if (allowedHosts.stream().anyMatch(host -> host.isBlank()
                || (host.contains("*") && !host.endsWith(":*"))))
                throw new IllegalArgumentException("MCP allowed hosts must be explicit hosts or an explicit wildcard port");
        }
    }
}
