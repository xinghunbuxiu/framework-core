package io.framework.auth.internal.oauth;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** RFC 7591 wire contracts; unsupported extension metadata is deliberately ignored. */
public final class OAuthDynamicClientRegistrationDtos {
    private OAuthDynamicClientRegistrationDtos() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RegistrationRequest(
            @JsonProperty("redirect_uris") List<String> redirectUris,
            @JsonProperty("token_endpoint_auth_method") String tokenEndpointAuthMethod,
            @JsonProperty("grant_types") List<String> grantTypes,
            @JsonProperty("response_types") List<String> responseTypes,
            @JsonProperty("client_name") String clientName,
            String scope) {}

    public record RegistrationResponse(
            @JsonProperty("client_id") String clientId,
            @JsonProperty("client_id_issued_at") long clientIdIssuedAt,
            @JsonProperty("redirect_uris") List<String> redirectUris,
            @JsonProperty("token_endpoint_auth_method") String tokenEndpointAuthMethod,
            @JsonProperty("grant_types") List<String> grantTypes,
            @JsonProperty("response_types") List<String> responseTypes,
            @JsonProperty("client_name") String clientName,
            String scope) {
        public RegistrationResponse {
            redirectUris = List.copyOf(redirectUris);
            grantTypes = List.copyOf(grantTypes);
            responseTypes = List.copyOf(responseTypes);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ErrorResponse(
            String error, @JsonProperty("error_description") String errorDescription) {}
}
