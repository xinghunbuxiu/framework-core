package io.framework.mcp.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.util.List;
import java.util.Set;

@Validated
@ConfigurationProperties(prefix = "framework.mcp")
public record McpProperties(
    @NotBlank String frameworkBaseUrl,
    @NotNull @Valid Security security
) {
    private static final String HTTP_SCHEME = "http";
    private static final String ROOT_PATH = "/";

    public McpProperties {
        if (frameworkBaseUrl == null || frameworkBaseUrl.isBlank())
            throw new IllegalArgumentException("FRAMEWORK_CORE_BASE_URL is required");
        URI baseUrl = URI.create(frameworkBaseUrl);
        boolean localBase = baseUrl.getHost() != null
            && Set.of("localhost", "127.0.0.1").contains(baseUrl.getHost());
        if (baseUrl.getScheme() == null
            || !Set.of("http", "https").contains(baseUrl.getScheme())
            || baseUrl.getHost() == null
            || baseUrl.getUserInfo() != null
            || baseUrl.getQuery() != null
            || baseUrl.getFragment() != null
            || (HTTP_SCHEME.equals(baseUrl.getScheme()) && !localBase))
            throw new IllegalArgumentException("FRAMEWORK_CORE_BASE_URL must use HTTPS, except localhost development");
    }

    public record Security(
        @NotEmpty List<String> allowedOrigins,
        @NotEmpty List<String> allowedHosts
    ) {
        public Security {
            allowedOrigins = List.copyOf(allowedOrigins);
            allowedHosts = List.copyOf(allowedHosts);
            for (String origin : allowedOrigins) {
                URI parsed = URI.create(origin);
                boolean localOrigin = parsed.getHost() != null
                    && Set.of("localhost", "127.0.0.1").contains(parsed.getHost());
                if (parsed.getScheme() == null
                    || !Set.of("http", "https").contains(parsed.getScheme())
                    || parsed.getHost() == null
                    || (parsed.getRawPath() != null && !parsed.getRawPath().isEmpty()
                        && !ROOT_PATH.equals(parsed.getRawPath()))
                    || parsed.getQuery() != null
                    || parsed.getFragment() != null
                    || origin.contains("*")
                    || (HTTP_SCHEME.equals(parsed.getScheme()) && !localOrigin))
                    throw new IllegalArgumentException("MCP origins must be exact HTTPS origins; HTTP is allowed only for localhost");
            }
            if (allowedHosts.stream().anyMatch(host -> host.isBlank()
                || (host.contains("*") && !host.endsWith(":*"))))
                throw new IllegalArgumentException("MCP allowed hosts must be explicit hosts or an explicit wildcard port");
        }
    }
}
