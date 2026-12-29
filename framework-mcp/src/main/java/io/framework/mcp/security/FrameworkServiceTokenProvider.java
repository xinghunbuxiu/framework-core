package io.framework.mcp.security;

import io.framework.api.security.FrameworkServiceCredentialFile;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Holds the MCP server's SERVICE credential and exchanges it for short-lived server-to-server
 * access. The agent's OAuth bearer token is never used here.
 */
@Component
public class FrameworkServiceTokenProvider {
    private final RestClient client;
    private final String clientId;
    private final String clientSecret;
    private volatile CachedToken cached;

    public FrameworkServiceTokenProvider(
            RestClient.Builder builder,
            io.framework.mcp.config.McpProperties properties,
            @Value("${framework.mcp.service.credential-file:}") String credentialFile) {
        if (credentialFile == null || credentialFile.isBlank())
            throw new IllegalStateException("Framework MCP SERVICE credential file is required");
        FrameworkServiceCredentialFile.Credential credential =
                FrameworkServiceCredentialFile.read(Path.of(credentialFile.trim()));
        this.client = builder.baseUrl(properties.frameworkBaseUrl()).build();
        this.clientId = credential.clientId();
        this.clientSecret = credential.clientSecret();
    }

    public String authorization() {
        CachedToken current = cached;
        if (current != null && current.refreshAfter().isAfter(Instant.now()))
            return "Bearer " + current.accessToken();
        synchronized (this) {
            current = cached;
            if (current != null && current.refreshAfter().isAfter(Instant.now()))
                return "Bearer " + current.accessToken();
            TokenIssue issued =
                    client.post()
                            .uri("/auth/service/token")
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(Map.of("clientId", clientId, "clientSecret", clientSecret))
                            .retrieve()
                            .body(TokenIssue.class);
            if (issued == null
                    || issued.accessToken() == null
                    || issued.accessToken().isBlank()
                    || issued.expiresIn() < 60)
                throw new IllegalStateException("Framework returned an invalid SERVICE token");
            cached =
                    new CachedToken(
                            issued.accessToken(),
                            Instant.now().plusSeconds(issued.expiresIn() - 30));
            return "Bearer " + issued.accessToken();
        }
    }

    private record TokenIssue(String accessToken, String tokenType, long expiresIn) {}

    private record CachedToken(String accessToken, Instant refreshAfter) {}
}
