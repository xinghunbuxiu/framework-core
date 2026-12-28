package io.framework.core.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.net.URI;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Configuration
public class FrameworkCorsConfiguration implements WebMvcConfigurer {
    private static final String HTTP_SCHEME = "http";
    private static final String ROOT_PATH = "/";
    private final List<String> allowedOrigins;

    public FrameworkCorsConfiguration(
        @Value("${framework.cors.allowed-origins:}") String configuredOrigins,
        @Value("${framework.auth.issuer-uri:}") String issuerUri
    ) {
        LinkedHashSet<String> origins = new LinkedHashSet<>();
        Arrays.stream(configuredOrigins.split(","))
            .map(String::trim)
            .filter(origin -> !origin.isEmpty())
            .forEach(origins::add);
        String issuerOrigin = issuerOrigin(issuerUri);
        if (issuerOrigin != null) origins.add(issuerOrigin);

        this.allowedOrigins = List.copyOf(origins);
        for (String origin : allowedOrigins) validateOrigin(origin);
    }

    List<String> allowedOrigins() {
        return allowedOrigins;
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

    private static String issuerOrigin(String issuerUri) {
        if (issuerUri == null || issuerUri.isBlank()) return null;
        URI parsed = URI.create(issuerUri.trim());
        if (parsed.getScheme() == null || parsed.getHost() == null) {
            throw new IllegalArgumentException(
                "framework.auth.issuer-uri must be an absolute HTTP(S) URI when CORS is configured");
        }
        StringBuilder origin = new StringBuilder();
        origin.append(parsed.getScheme()).append("://").append(parsed.getHost());
        if (parsed.getPort() >= 0) origin.append(':').append(parsed.getPort());
        return origin.toString();
    }

    private static void validateOrigin(String origin) {
        URI parsed = URI.create(origin);
        boolean localOrigin = parsed.getHost() != null
            && Set.of("localhost", "127.0.0.1").contains(parsed.getHost());
        if (parsed.getScheme() == null
            || !Set.of("http", "https").contains(parsed.getScheme())
            || parsed.getHost() == null
            || (HTTP_SCHEME.equals(parsed.getScheme()) && !localOrigin)
            || (parsed.getRawPath() != null && !parsed.getRawPath().isEmpty()
                && !ROOT_PATH.equals(parsed.getRawPath()))
            || parsed.getQuery() != null
            || parsed.getFragment() != null
            || origin.contains("*")) {
            throw new IllegalArgumentException(
                "Framework CORS origins must be explicit HTTP(S) origins without paths or wildcards");
        }
    }
}
