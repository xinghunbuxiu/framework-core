package io.framework.auth.internal.human;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.oauth.OAuthTokenService;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class DelegatedHumanAssertionServiceTest {
    private static final String SECRET = "delegated-assertion-test-secret-at-least-32-bytes";
    private static final String AUDIENCE = "https://framework.example.test/gate";
    private final DSLContext dsl = mock(DSLContext.class);
    private final HumanSessionService sessions = mock(HumanSessionService.class);
    private final OAuthTokenService oauthTokens = mock(OAuthTokenService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final AuthenticatedContext service =
            new AuthenticatedContext("mcp-service", UUID.randomUUID(), null, Map.of());

    @Test
    void missingGateAudienceFailsClosedAtConstruction() {
        assertThatThrownBy(
                        () ->
                                new DelegatedHumanAssertionService(
                                        dsl, sessions, oauthTokens, mapper, SECRET, ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("framework.auth.gate-audience-uri");
        verifyNoInteractions(dsl, sessions, oauthTokens);
    }

    @Test
    void wrongAudienceIsRejectedBeforeAnyPersistenceOrSessionLookup() throws Exception {
        var assertions =
                new DelegatedHumanAssertionService(
                        dsl, sessions, oauthTokens, mapper, SECRET, AUDIENCE);
        long now = java.time.Instant.now().getEpochSecond();
        String token =
                signed(
                        Map.of(
                                "iss",
                                "framework-core",
                                "aud",
                                "https://attacker.example/gate",
                                "token_use",
                                "delegated_human",
                                "iat",
                                now,
                                "exp",
                                now + 30,
                                "jti",
                                UUID.randomUUID().toString(),
                                "service_client_id",
                                service.clientId(),
                                "service_node_id",
                                service.serviceNodeId().toString()));

        assertStatus(() -> assertions.consume("Bearer " + token, service), HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(dsl, sessions, oauthTokens);
    }

    @Test
    void ordinaryHumanAccessTokenUseIsRejectedByDelegatedValidator() throws Exception {
        var assertions =
                new DelegatedHumanAssertionService(
                        dsl, sessions, oauthTokens, mapper, SECRET, AUDIENCE);
        long now = java.time.Instant.now().getEpochSecond();
        String token =
                signed(
                        Map.of(
                                "iss",
                                "framework-core",
                                "aud",
                                AUDIENCE,
                                "token_use",
                                "human_access",
                                "iat",
                                now,
                                "exp",
                                now + 30,
                                "jti",
                                UUID.randomUUID().toString(),
                                "service_client_id",
                                service.clientId(),
                                "service_node_id",
                                service.serviceNodeId().toString()));

        assertStatus(() -> assertions.consume("Bearer " + token, service), HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(dsl, sessions, oauthTokens);
    }

    @Test
    void assertionBoundToDifferentServiceIdentityIsRejected() throws Exception {
        var assertions =
                new DelegatedHumanAssertionService(
                        dsl, sessions, oauthTokens, mapper, SECRET, AUDIENCE);
        long now = java.time.Instant.now().getEpochSecond();
        String token =
                signed(
                        Map.of(
                                "iss",
                                "framework-core",
                                "aud",
                                AUDIENCE,
                                "token_use",
                                "delegated_human",
                                "iat",
                                now,
                                "exp",
                                now + 30,
                                "jti",
                                UUID.randomUUID().toString(),
                                "service_client_id",
                                "another-service",
                                "service_node_id",
                                service.serviceNodeId().toString()));

        assertStatus(() -> assertions.consume("Bearer " + token, service), HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(dsl, sessions, oauthTokens);
    }

    @Test
    void wrongIssuerAndExpiredAssertionsAreRejected() throws Exception {
        var assertions =
                new DelegatedHumanAssertionService(
                        dsl, sessions, oauthTokens, mapper, SECRET, AUDIENCE);
        long now = java.time.Instant.now().getEpochSecond();
        String wrongIssuer =
                signed(
                        Map.of(
                                "iss",
                                "untrusted-issuer",
                                "aud",
                                AUDIENCE,
                                "token_use",
                                "delegated_human",
                                "iat",
                                now,
                                "exp",
                                now + 30,
                                "jti",
                                UUID.randomUUID().toString(),
                                "service_client_id",
                                service.clientId(),
                                "service_node_id",
                                service.serviceNodeId().toString()));
        String expired =
                signed(
                        Map.of(
                                "iss",
                                "framework-core",
                                "aud",
                                AUDIENCE,
                                "token_use",
                                "delegated_human",
                                "iat",
                                now - 31,
                                "exp",
                                now - 1,
                                "jti",
                                UUID.randomUUID().toString(),
                                "service_client_id",
                                service.clientId(),
                                "service_node_id",
                                service.serviceNodeId().toString()));

        assertStatus(
                () -> assertions.consume("Bearer " + wrongIssuer, service),
                HttpStatus.UNAUTHORIZED);
        assertStatus(
                () -> assertions.consume("Bearer " + expired, service), HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(dsl, sessions, oauthTokens);
    }

    @Test
    void invalidSignatureAndMalformedJtiAreRejected() throws Exception {
        var assertions =
                new DelegatedHumanAssertionService(
                        dsl, sessions, oauthTokens, mapper, SECRET, AUDIENCE);
        long now = java.time.Instant.now().getEpochSecond();
        Map<String, Object> claims =
                Map.of(
                        "iss",
                        "framework-core",
                        "aud",
                        AUDIENCE,
                        "token_use",
                        "delegated_human",
                        "iat",
                        now,
                        "exp",
                        now + 30,
                        "jti",
                        UUID.randomUUID().toString(),
                        "service_client_id",
                        service.clientId(),
                        "service_node_id",
                        service.serviceNodeId().toString());
        String invalidSignature = signedWith("different-signing-secret-at-least-32-bytes", claims);
        String malformedJti =
                signed(
                        Map.ofEntries(
                                Map.entry("iss", "framework-core"),
                                Map.entry("aud", AUDIENCE),
                                Map.entry("token_use", "delegated_human"),
                                Map.entry("iat", now),
                                Map.entry("exp", now + 30),
                                Map.entry("jti", "not-a-uuid"),
                                Map.entry("service_client_id", service.clientId()),
                                Map.entry("service_node_id", service.serviceNodeId().toString()),
                                Map.entry("sub", UUID.randomUUID().toString()),
                                Map.entry("sid", UUID.randomUUID().toString()),
                                Map.entry("cid", UUID.randomUUID().toString()),
                                Map.entry("oauth_access_token_id", UUID.randomUUID().toString()),
                                Map.entry("grant_id", UUID.randomUUID().toString()),
                                Map.entry("oauth_client_id", "client-a"),
                                Map.entry("resource", "https://mcp.example.test/mcp"),
                                Map.entry("cr", 1),
                                Map.entry("hr", 1)));

        assertStatus(
                () -> assertions.consume("Bearer " + invalidSignature, service),
                HttpStatus.UNAUTHORIZED);
        assertStatus(
                () -> assertions.consume("Bearer " + malformedJti, service),
                HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(dsl, sessions, oauthTokens);
    }

    @Test
    void purgeExpiredRejectsInvalidArgs() {
        var assertions =
                new DelegatedHumanAssertionService(
                        dsl, sessions, oauthTokens, mapper, SECRET, AUDIENCE);
        assertThatThrownBy(() -> assertions.purgeExpired(null, 10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cutoff");
        assertThatThrownBy(() -> assertions.purgeExpired(java.time.OffsetDateTime.now(), 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> assertions.purgeExpired(java.time.OffsetDateTime.now(), 5_001))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        verifyNoInteractions(dsl);
    }

    private String signed(Map<String, Object> claims) throws Exception {
        return signedWith(SECRET, claims);
    }

    private String signedWith(String secret, Map<String, Object> claims) throws Exception {
        String header =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                mapper.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
        String payload =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(mapper.writeValueAsBytes(claims));
        String unsigned = header + "." + payload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(mac.doFinal(unsigned.getBytes(StandardCharsets.US_ASCII)));
        return unsigned + "." + signature;
    }

    private void assertStatus(Runnable action, HttpStatus status) {
        assertThatThrownBy(action::run)
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                org.assertj.core.api.Assertions.assertThat(
                                                ((ResponseStatusException) exception)
                                                        .getStatusCode())
                                        .isEqualTo(status));
    }
}
