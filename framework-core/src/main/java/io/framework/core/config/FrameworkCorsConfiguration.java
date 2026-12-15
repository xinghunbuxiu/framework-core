package io.framework.core.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

@Configuration
public class FrameworkCorsConfiguration implements WebMvcConfigurer {
    private final List<String> allowedOrigins;

    public FrameworkCorsConfiguration(
        @Value("${framework.cors.allowed-origins:}") String configuredOrigins
    ) {
        this.allowedOrigins = Arrays.stream(configuredOrigins.split(","))
            .map(String::trim)
            .filter(origin -> !origin.isEmpty())
            .toList();

        for (String origin : allowedOrigins) {
            URI parsed = URI.create(origin);
            boolean localOrigin = parsed.getHost() != null
                && Set.of("localhost", "127.0.0.1").contains(parsed.getHost());
            if (parsed.getScheme() == null
                || !Set.of("http", "https").contains(parsed.getScheme())
                || parsed.getHost() == null
                || ("http".equals(parsed.getScheme()) && !localOrigin)
                || (parsed.getRawPath() != null && !parsed.getRawPath().isEmpty()
                    && !"/".equals(parsed.getRawPath()))
                || parsed.getQuery() != null
                || parsed.getFragment() != null
                || origin.contains("*")) {
                throw new IllegalArgumentException(
                    "Framework CORS origins must be explicit HTTP(S) origins without paths or wildcards");
            }
        }
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (allowedOrigins.isEmpty()) return;

        registry.addMapping("/**")
            .allowedOrigins(allowedOrigins.toArray(String[]::new))
            .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
            .allowedHeaders("Accept", "Authorization", "Content-Type",
                "X-Human-Authorization", "X-Delegated-Human-Authorization", "X-Correlation-ID")
            .exposedHeaders("X-Correlation-ID")
            .allowCredentials(false)
            .maxAge(600);
    }
}
