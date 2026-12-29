package io.framework.auth.internal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.CallerApp;
import io.framework.api.app.CallerAppLookup;
import io.framework.api.app.CallerApps;
import io.framework.api.security.AuthenticatedContext;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ServiceTokenAudienceTest {
    private static final String SECRET = "shared-test-signing-secret-at-least-32-bytes";
    private static final String AUDIENCE_A = "https://deployment-a.example.test/gate";
    private static final String AUDIENCE_B = "https://deployment-b.example.test/gate";

    private final ServiceCredentialService credentials = mock(ServiceCredentialService.class);
    private final CallerAppLookup callerApps = mock(CallerAppLookup.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private ServiceCredentialDtos.CredentialPrincipal principal;

    @BeforeEach
    void setUp() {
        reset(credentials, callerApps);
        principal =
                new ServiceCredentialDtos.CredentialPrincipal(
                        UUID.randomUUID(),
                        "svc-client",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        3L,
                        2L,
                        1L,
                        4L);
        when(credentials.authenticate("svc-client", "svc-secret")).thenReturn(principal);
        when(credentials.validateTokenCredential(principal.credentialId())).thenReturn(principal);
        when(callerApps.find(principal.appNodeId()))
                .thenReturn(Optional.of(new CallerApp(principal.appNodeId(), "demo.app")));
    }

    @Test
    void blankAudienceFailsClosedAtConstruction() {
        assertThatThrownBy(
                        () -> new ServiceTokenService(credentials, callerApps, mapper, SECRET, " "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("framework.auth.gate-audience-uri");
        verify(credentials, never()).authenticate(any(), any());
        verify(credentials, never()).validateTokenCredential(any());
    }

    @Test
    void issuedTokenCarriesExactConfiguredAudience() throws Exception {
        var tokens = new ServiceTokenService(credentials, callerApps, mapper, SECRET, AUDIENCE_A);
        String accessToken = tokens.issue("svc-client", "svc-secret").accessToken();
        JsonNode claims = claims(accessToken);
        assertThat(claims.path("aud").asText()).isEqualTo(AUDIENCE_A);
        assertThat(claims.path("iss").asText()).isEqualTo("framework-core");
        AuthenticatedContext context = tokens.validate("Bearer " + accessToken);
        assertThat(context.clientId()).isEqualTo(principal.clientId());
        assertThat(context.serviceNodeId()).isEqualTo(principal.identityNodeId());
        assertThat(context.attributes().get(CallerApps.ATTR_APP_CODE)).isEqualTo("demo.app");
    }

    @Test
    void missingAudienceIsRejectedWithoutCredentialLookup() throws Exception {
        var tokens = new ServiceTokenService(credentials, callerApps, mapper, SECRET, AUDIENCE_A);
        String token = signed(claimsWithoutAudience());
        assertUnauthorized(() -> tokens.validate("Bearer " + token));
        verify(credentials, never()).validateTokenCredential(any());
        verify(credentials, never()).authenticate(any(), any());
    }

    @Test
    void wrongAudienceIsRejectedWithoutCredentialLookup() throws Exception {
        var tokens = new ServiceTokenService(credentials, callerApps, mapper, SECRET, AUDIENCE_A);
        Map<String, Object> claims = baseClaims();
        claims.put("aud", AUDIENCE_B);
        String token = signed(claims);
        assertUnauthorized(() -> tokens.validate("Bearer " + token));
        verify(credentials, never()).validateTokenCredential(any());
        verify(credentials, never()).authenticate(any(), any());
    }

    @Test
    void sharedSigningKeyDifferentAudienceIsRejectedAcrossDeployments() {
        var deploymentA =
                new ServiceTokenService(credentials, callerApps, mapper, SECRET, AUDIENCE_A);
        var deploymentB =
                new ServiceTokenService(credentials, callerApps, mapper, SECRET, AUDIENCE_B);

        String tokenForA = deploymentA.issue("svc-client", "svc-secret").accessToken();
        AuthenticatedContext accepted = deploymentA.validate("Bearer " + tokenForA);
        assertThat(accepted.clientId()).isEqualTo("svc-client");

        assertUnauthorized(() -> deploymentB.validate("Bearer " + tokenForA));
    }

    private Map<String, Object> baseClaims() {
        long now = java.time.Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "framework-core");
        claims.put("aud", AUDIENCE_A);
        claims.put("sub", principal.identityNodeId().toString());
        claims.put("app", principal.appNodeId().toString());
        claims.put("iid", principal.instanceNodeId().toString());
        claims.put("cid", principal.credentialId().toString());
        claims.put("client_id", principal.clientId());
        claims.put("cr", principal.credentialRevision());
        claims.put("ar", principal.appRevision());
        claims.put("ir", principal.instanceRevision());
        claims.put("sr", principal.identityRevision());
        claims.put("token_use", "service_access");
        claims.put("iat", now);
        claims.put("exp", now + 300);
        claims.put("jti", UUID.randomUUID().toString());
        return claims;
    }

    private Map<String, Object> claimsWithoutAudience() {
        Map<String, Object> claims = baseClaims();
        claims.remove("aud");
        return claims;
    }

    private JsonNode claims(String accessToken) throws Exception {
        String payload = accessToken.split("\\.", -1)[1];
        return mapper.readTree(Base64.getUrlDecoder().decode(payload));
    }

    private String signed(Map<String, Object> claims) throws Exception {
        String header = encode(Map.of("alg", "HS256", "typ", "JWT"));
        String body = encode(claims);
        String unsigned = header + "." + body;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(mac.doFinal(unsigned.getBytes(StandardCharsets.US_ASCII)));
        return unsigned + "." + signature;
    }

    private String encode(Object value) throws Exception {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(mapper.writeValueAsBytes(value));
    }

    private static void assertUnauthorized(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }
}
