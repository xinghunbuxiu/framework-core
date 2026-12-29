package io.framework.mcp.gate;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class GateClient {
    private final RestClient client;

    public GateClient(
            RestClient.Builder builder, io.framework.mcp.config.McpProperties properties) {
        this.client = builder.baseUrl(properties.frameworkBaseUrl()).build();
    }

    public OAuthTokenIntrospection introspect(
            String oauthAccessToken, String resourceUri, String serviceAuthorization) {
        OAuthTokenIntrospection result =
                client.post()
                        .uri("/oauth/introspect")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", serviceAuthorization)
                        .body(Map.of("token", oauthAccessToken, "resource", resourceUri))
                        .retrieve()
                        .body(OAuthTokenIntrospection.class);
        if (result == null)
            throw new IllegalStateException(
                    "Framework returned an empty OAuth introspection response");
        return result;
    }

    public String delegateHuman(
            String oauthAccessToken, String resourceUri, String serviceAuthorization) {
        DelegatedHumanAssertion result =
                client.post()
                        .uri("/oauth/delegate-human")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", serviceAuthorization)
                        .body(Map.of("token", oauthAccessToken, "resource", resourceUri))
                        .retrieve()
                        .body(DelegatedHumanAssertion.class);
        if (result == null
                || result.authorization() == null
                || !result.authorization().startsWith("Bearer "))
            throw new IllegalStateException(
                    "Framework returned an invalid delegated HUMAN assertion");
        return result.authorization();
    }

    private record DelegatedHumanAssertion(String authorization, long expiresIn) {}

    public ActionCatalog catalog(String serviceAuthorization) {
        ActionCatalog catalog =
                client.get()
                        .uri("/gate/catalog")
                        .header("Authorization", serviceAuthorization)
                        .retrieve()
                        .body(ActionCatalog.class);
        if (catalog == null
                || catalog.schemaVersion() != 2
                || catalog.actions() == null
                || catalog.packs() == null)
            throw new IllegalStateException(
                    "Framework returned an unsupported or empty Gate action catalog");
        return catalog;
    }

    public JsonNode invoke(
            ActionCatalog.ActionDescriptor action,
            JsonNode input,
            String serviceAuthorization,
            String delegatedHumanAuthorization,
            String correlationId) {
        RestClient.RequestBodySpec request =
                client.post()
                        .uri("/gate/invoke")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Correlation-ID", correlationId);
        // HUMAN-only MCP calls still send the built-in SERVICE credential because the
        // delegated assertion is bound to that transport identity. Gate does not treat it
        // as the action's SERVICE principal unless the Manifest requires SERVICE.
        if ((action.requiresService() || delegatedHumanAuthorization != null)
                && serviceAuthorization != null)
            request.header("Authorization", serviceAuthorization);
        if (action.requiresHuman() && delegatedHumanAuthorization != null)
            request.header("X-Delegated-Human-Authorization", delegatedHumanAuthorization);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", action.action());
        body.put("input", Objects.requireNonNull(input, "input"));
        return request.body(body).retrieve().body(JsonNode.class);
    }
}
