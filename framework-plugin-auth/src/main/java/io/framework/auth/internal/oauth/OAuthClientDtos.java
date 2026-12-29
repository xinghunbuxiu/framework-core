package io.framework.auth.internal.oauth;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class OAuthClientDtos {
    private OAuthClientDtos() {}

    public record CreateRequest(
            String clientName,
            String clientType,
            List<String> redirectUris,
            List<String> allowedScopes,
            List<String> allowedResources) {
        public CreateRequest {
            redirectUris = immutableCopy(redirectUris);
            allowedScopes = immutableCopy(allowedScopes);
            allowedResources = immutableCopy(allowedResources);
        }
    }

    public record IssuedClient(
            UUID id,
            String clientId,
            String clientSecret,
            String clientName,
            String clientType,
            String tokenEndpointAuthMethod,
            List<String> redirectUris,
            List<String> grantTypes,
            List<String> responseTypes,
            List<String> allowedScopes,
            List<String> allowedResources,
            String status,
            long revision) {
        public IssuedClient {
            redirectUris = immutableCopy(redirectUris);
            grantTypes = immutableCopy(grantTypes);
            responseTypes = immutableCopy(responseTypes);
            allowedScopes = immutableCopy(allowedScopes);
            allowedResources = immutableCopy(allowedResources);
        }
    }

    public record ClientView(
            UUID id,
            String clientId,
            String clientName,
            String clientType,
            String tokenEndpointAuthMethod,
            List<String> redirectUris,
            List<String> grantTypes,
            List<String> responseTypes,
            List<String> allowedScopes,
            List<String> allowedResources,
            String status,
            long revision,
            UUID createdByNodeId,
            String registrationSource,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
        public ClientView {
            redirectUris = immutableCopy(redirectUris);
            grantTypes = immutableCopy(grantTypes);
            responseTypes = immutableCopy(responseTypes);
            allowedScopes = immutableCopy(allowedScopes);
            allowedResources = immutableCopy(allowedResources);
        }
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return values == null ? null : List.copyOf(values);
    }
}
