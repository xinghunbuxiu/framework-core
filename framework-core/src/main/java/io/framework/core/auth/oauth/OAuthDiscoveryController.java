package io.framework.core.auth.oauth;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Duration;
import java.util.List;

@RestController
public class OAuthDiscoveryController {
    private final String issuer;
    private final String resourceUri;

    public OAuthDiscoveryController(
        @Value("${framework.auth.issuer-uri:}") String issuer,
        @Value("${framework.auth.oauth.resource-uri:}") String resourceUri
    ) {
        this.issuer = canonicalHttpsUri(issuer, "OAuth issuer");
        this.resourceUri = canonicalHttpsUri(resourceUri, "OAuth protected resource");
    }

    @GetMapping("/.well-known/oauth-authorization-server")
    public ResponseEntity<AuthorizationServerMetadata> authorizationServerMetadata() {
        requireConfigured(issuer, "OAuth issuer URI is not configured");
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)))
            .body(new AuthorizationServerMetadata(
                issuer,
                issuer + "/oauth/authorize",
                issuer + "/oauth/token",
                List.of("code"),
                List.of(OAuthCodes.GRANT_AUTHORIZATION_CODE, OAuthCodes.GRANT_REFRESH_TOKEN),
                List.of("S256"),
                List.of("none", "client_secret_basic"),
                issuer + "/oauth/revoke",
                List.of("none", "client_secret_basic")
            ));
    }

    @GetMapping({"/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/**"})
    public ResponseEntity<ProtectedResourceMetadata> protectedResourceMetadata() {
        requireConfigured(issuer, "OAuth issuer URI is not configured");
        requireConfigured(resourceUri, "OAuth protected resource URI is not configured");
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)))
            .body(new ProtectedResourceMetadata(resourceUri, List.of(issuer),
                List.of("mcp:tools"), List.of("header")));
    }

    private String canonicalHttpsUri(String value, String label) {
        if (value == null || value.isBlank()) return "";
        try {
            URI uri = URI.create(value.trim());
            boolean local = uri.getHost() != null
                && List.of("localhost", "127.0.0.1").contains(uri.getHost());
            if (!uri.isAbsolute() || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null
                || !(OAuthCodes.URI_SCHEME_HTTPS.equalsIgnoreCase(uri.getScheme())
                    || (OAuthCodes.URI_SCHEME_HTTP.equalsIgnoreCase(uri.getScheme()) && local)))
                throw new IllegalArgumentException();
            String normalized = uri.normalize().toString();
            while (normalized.endsWith("/")) normalized = normalized.substring(0, normalized.length() - 1);
            return normalized;
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(label + " must be an absolute HTTPS URI (HTTP only on localhost)", exception);
        }
    }

    private void requireConfigured(String value, String message) {
        if (value.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }

    public record AuthorizationServerMetadata(
        String issuer,
        @JsonProperty("authorization_endpoint") String authorizationEndpoint,
        @JsonProperty("token_endpoint") String tokenEndpoint,
        @JsonProperty("response_types_supported") List<String> responseTypesSupported,
        @JsonProperty("grant_types_supported") List<String> grantTypesSupported,
        @JsonProperty("code_challenge_methods_supported") List<String> codeChallengeMethodsSupported,
        @JsonProperty("token_endpoint_auth_methods_supported") List<String> tokenEndpointAuthMethodsSupported,
        @JsonProperty("revocation_endpoint") String revocationEndpoint,
        @JsonProperty("revocation_endpoint_auth_methods_supported")
            List<String> revocationEndpointAuthMethodsSupported
    ) {
        public AuthorizationServerMetadata {
            responseTypesSupported = List.copyOf(responseTypesSupported);
            grantTypesSupported = List.copyOf(grantTypesSupported);
            codeChallengeMethodsSupported = List.copyOf(codeChallengeMethodsSupported);
            tokenEndpointAuthMethodsSupported = List.copyOf(tokenEndpointAuthMethodsSupported);
            revocationEndpointAuthMethodsSupported = List.copyOf(revocationEndpointAuthMethodsSupported);
        }
    }

    public record ProtectedResourceMetadata(
        String resource,
        @JsonProperty("authorization_servers") List<String> authorizationServers,
        @JsonProperty("scopes_supported") List<String> scopesSupported,
        @JsonProperty("bearer_methods_supported") List<String> bearerMethodsSupported
    ) {
        public ProtectedResourceMetadata {
            authorizationServers = List.copyOf(authorizationServers);
            scopesSupported = List.copyOf(scopesSupported);
            bearerMethodsSupported = List.copyOf(bearerMethodsSupported);
        }
    }
}
