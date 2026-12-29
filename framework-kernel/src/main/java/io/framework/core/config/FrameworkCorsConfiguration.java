package io.framework.core.config;

import io.framework.api.security.FrameworkEndpointPolicy;
import java.net.URI;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class FrameworkCorsConfiguration implements WebMvcConfigurer {
    private final List<String> allowedOrigins;

    public FrameworkCorsConfiguration(
            @Value("${framework.cors.allowed-origins:}") String configuredOrigins,
            @Value("${framework.auth.issuer-uri:}") String issuerUri,
            FrameworkEndpointPolicy endpointPolicy) {
        LinkedHashSet<String> origins = new LinkedHashSet<>();
        Arrays.stream(configuredOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .forEach(origins::add);
        String issuerOrigin = issuerOrigin(issuerUri);
        if (issuerOrigin != null) origins.add(issuerOrigin);

        this.allowedOrigins = List.copyOf(origins);
        for (String origin : allowedOrigins) endpointPolicy.requireOrigin(origin);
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
                .allowedHeaders(
                        "Accept",
                        "Authorization",
                        "Content-Type",
                        "X-Human-Authorization",
                        "X-Delegated-Human-Authorization",
                        "X-Correlation-ID")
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
}
