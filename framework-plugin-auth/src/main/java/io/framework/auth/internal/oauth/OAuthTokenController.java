package io.framework.auth.internal.oauth;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/oauth")
public class OAuthTokenController {
    private final OAuthTokenService tokens;
    private final OAuthAuthorizationCodeExchangeCoordinator codeExchanges;

    public OAuthTokenController(
            OAuthTokenService tokens, OAuthAuthorizationCodeExchangeCoordinator codeExchanges) {
        this.tokens = tokens;
        this.codeExchanges = codeExchanges;
    }

    @PostMapping(value = "/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<TokenResponse> token(
            @RequestParam("grant_type") String grantType,
            @RequestParam(value = "client_id", required = false) String clientId,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "redirect_uri", required = false) String redirectUri,
            @RequestParam(value = "code_verifier", required = false) String codeVerifier,
            @RequestParam(value = "refresh_token", required = false) String refreshToken,
            @RequestParam(value = "resource", required = false) String resource,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false)
                    String authorization) {
        OAuthTokenService.TokenRequest request =
                new OAuthTokenService.TokenRequest(
                        grantType,
                        clientId,
                        code,
                        redirectUri,
                        codeVerifier,
                        refreshToken,
                        resource);
        OAuthTokenService.TokenResponse result =
                OAuthCodes.GRANT_AUTHORIZATION_CODE.equals(grantType)
                        ? codeExchanges.exchange(request, authorization)
                        : tokens.refresh(request, authorization);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(
                        new TokenResponse(
                                result.accessToken(),
                                result.tokenType(),
                                result.expiresIn(),
                                result.refreshToken(),
                                result.scope(),
                                result.resource()));
    }

    @PostMapping(value = "/revoke", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Void> revoke(
            @RequestParam(value = "token", required = false) String token,
            @RequestParam(value = "client_id", required = false) String clientId,
            @RequestParam(value = "token_type_hint", required = false) String tokenTypeHint,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false)
                    String authorization) {
        tokens.revoke(
                new OAuthTokenService.TokenRevocationRequest(clientId, token, tokenTypeHint),
                authorization);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .build();
    }

    public record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("token_type") String tokenType,
            @JsonProperty("expires_in") long expiresIn,
            @JsonProperty("refresh_token") String refreshToken,
            @JsonProperty("scope") String scope,
            @JsonProperty("resource") String resource) {}
}
