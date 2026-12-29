package io.framework.auth.internal.human;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_GATE_DELEGATED_HUMAN_ASSERTION;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.JwtConstants;
import io.framework.auth.internal.oauth.OAuthTokenService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Issues and consumes short-lived, Gate-audience-bound, one-time delegated HUMAN assertions. Raw
 * assertions are returned only to the caller and are never persisted or logged.
 */
@Service
public class DelegatedHumanAssertionService
        implements io.framework.api.security.DelegatedHumanAuthentication {

    private static final String ISSUER = "framework-core";

    private static final long TTL_SECONDS = 30;

    private final DSLContext dsl;

    private final HumanSessionService sessions;

    private final OAuthTokenService oauthTokens;

    private final ObjectMapper mapper;

    private final byte[] signingKey;

    private final String gateAudience;

    public DelegatedHumanAssertionService(
            DSLContext dsl,
            HumanSessionService sessions,
            OAuthTokenService oauthTokens,
            ObjectMapper mapper,
            @Value("${framework.auth.service-token-signing-secret:}") String signingSecret,
            @Value("${framework.auth.gate-audience-uri:}") String gateAudience) {
        if (signingSecret == null || signingSecret.getBytes(StandardCharsets.UTF_8).length < 32)
            throw new IllegalStateException(
                    "Framework token signing secret must contain at least 32 bytes");
        String audience = gateAudience == null ? "" : gateAudience.trim();
        if (audience.isBlank())
            throw new IllegalStateException(
                    "framework.auth.gate-audience-uri must be configured for this deployment");
        this.dsl = dsl;
        this.sessions = sessions;
        this.oauthTokens = oauthTokens;
        this.mapper = mapper;
        this.signingKey = signingSecret.getBytes(StandardCharsets.UTF_8);
        this.gateAudience = audience;
    }

    @Transactional
    public IssuedAssertion issue(
            AuthenticatedContext service,
            OAuthTokenService.TokenIntrospection source,
            UUID correlationId) {
        if (service == null
                || service.clientId() == null
                || service.serviceNodeId() == null
                || source == null
                || !source.active()
                || source.accessTokenId() == null
                || source.grantId() == null
                || source.clientId() == null
                || source.subject() == null
                || source.sessionId() == null
                || source.resource() == null
                || source.scope() == null
                || !java.util.Arrays.asList(source.scope().split("\\s+")).contains("mcp:tools"))
            throw unauthorized();
        UUID accessTokenId = UUID.fromString(source.accessTokenId());
        UUID grantId = UUID.fromString(source.grantId());
        UUID humanNodeId = UUID.fromString(source.subject());
        UUID sessionId = UUID.fromString(source.sessionId());
        io.framework.api.auth.HumanPrincipal principal = sessions.validate(sessionId);
        if (!principal.humanIdentityNodeId().equals(humanNodeId)
                || !oauthTokens.isActiveDelegationSource(
                        accessTokenId,
                        grantId,
                        source.clientId(),
                        humanNodeId,
                        sessionId,
                        source.resource())) throw unauthorized();
        long issuedAt = Instant.now().getEpochSecond();
        long expiresAt = issuedAt + TTL_SECONDS;
        String jti = UUID.randomUUID().toString();
        var header =
                mapper.createObjectNode()
                        .put("alg", JwtConstants.ALGORITHM_HS256)
                        .put("typ", JwtConstants.TYPE_JWT);
        var claims =
                mapper.createObjectNode()
                        .put("iss", ISSUER)
                        .put("aud", gateAudience)
                        .put("token_use", JwtConstants.TOKEN_USE_DELEGATED_HUMAN)
                        .put("sub", humanNodeId.toString())
                        .put("sid", sessionId.toString())
                        .put("cid", principal.credentialId().toString())
                        .put("cr", principal.credentialRevision())
                        .put("hr", principal.identityRevision())
                        .put("service_client_id", service.clientId())
                        .put("service_node_id", service.serviceNodeId().toString())
                        .put("oauth_access_token_id", accessTokenId.toString())
                        .put("grant_id", grantId.toString())
                        .put("oauth_client_id", source.clientId())
                        .put("resource", source.resource())
                        .put("iat", issuedAt)
                        .put("exp", expiresAt)
                        .put("jti", jti);
        String unsigned = encode(header) + "." + encode(claims);
        String assertion = unsigned + "." + sign(unsigned);
        var t = FW_AUTH_GATE_DELEGATED_HUMAN_ASSERTION;
        OffsetDateTime issuedAtTime = OffsetDateTime.now();
        dsl.insertInto(t)
                .columns(
                        t.ID,
                        t.JTI,
                        t.ASSERTION_HASH,
                        t.AUDIENCE_URI,
                        t.SERVICE_CLIENT_ID,
                        t.SERVICE_NODE_ID,
                        t.OAUTH_ACCESS_TOKEN_ID,
                        t.GRANT_ID,
                        t.OAUTH_CLIENT_ID,
                        t.HUMAN_NODE_ID,
                        t.HUMAN_SESSION_ID,
                        t.HUMAN_CREDENTIAL_ID,
                        t.CORRELATION_ID,
                        t.ISSUED_AT,
                        t.EXPIRES_AT)
                .values(
                        UUID.randomUUID(),
                        jti,
                        hash(assertion),
                        gateAudience,
                        service.clientId(),
                        service.serviceNodeId(),
                        accessTokenId,
                        grantId,
                        source.clientId(),
                        humanNodeId,
                        sessionId,
                        principal.credentialId(),
                        correlationId,
                        issuedAtTime,
                        issuedAtTime.plusSeconds(TTL_SECONDS))
                .execute();
        return new IssuedAssertion("Bearer " + assertion, TTL_SECONDS);
    }

    /**
     * The REQUIRES_NEW transaction commits one-time consumption before Gate invokes the business
     * handler. Downstream failures therefore cannot make this assertion reusable.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuthenticatedContext consume(String authorization, AuthenticatedContext service) {
        if (authorization == null
                || !authorization.startsWith("Bearer ")
                || authorization.substring(7).isBlank()
                || service == null
                || service.clientId() == null
                || service.serviceNodeId() == null) throw unauthorized();
        String assertion = authorization.substring(7);
        JsonNode claims = verify(assertion);
        long now = Instant.now().getEpochSecond();
        requireBoundClaims(claims, service, now);
        UUID humanNodeId = uuid(claims, "sub");
        UUID sessionId = uuid(claims, "sid");
        UUID credentialId = uuid(claims, "cid");
        UUID accessTokenId = uuid(claims, "oauth_access_token_id");
        UUID grantId = uuid(claims, "grant_id");
        UUID serviceNodeId = uuid(claims, "service_node_id");
        UUID jti = uuid(claims, "jti");
        String oauthClientId = claims.path("oauth_client_id").asText();
        String resource = claims.path("resource").asText();
        if (oauthClientId.isBlank() || resource.isBlank()) throw unauthorized();
        io.framework.api.auth.HumanPrincipal principal = sessions.validate(sessionId);
        if (!principal.humanIdentityNodeId().equals(humanNodeId)
                || !principal.credentialId().equals(credentialId)
                || principal.credentialRevision() != claims.path("cr").asLong(-1)
                || principal.identityRevision() != claims.path("hr").asLong(-1)
                || !oauthTokens.isActiveDelegationSource(
                        accessTokenId, grantId, oauthClientId, humanNodeId, sessionId, resource))
            throw unauthorized();
        var t = FW_AUTH_GATE_DELEGATED_HUMAN_ASSERTION;
        var consumed =
                dsl.update(t)
                        .set(t.CONSUMED_AT, currentOffsetDateTime())
                        .where(
                                t.JTI.eq(jti.toString())
                                        .and(t.ASSERTION_HASH.eq(hash(assertion)))
                                        .and(t.AUDIENCE_URI.eq(gateAudience))
                                        .and(t.SERVICE_CLIENT_ID.eq(service.clientId()))
                                        .and(t.SERVICE_NODE_ID.eq(serviceNodeId))
                                        .and(t.OAUTH_ACCESS_TOKEN_ID.eq(accessTokenId))
                                        .and(t.GRANT_ID.eq(grantId))
                                        .and(t.OAUTH_CLIENT_ID.eq(oauthClientId))
                                        .and(t.HUMAN_NODE_ID.eq(humanNodeId))
                                        .and(t.HUMAN_SESSION_ID.eq(sessionId))
                                        .and(t.HUMAN_CREDENTIAL_ID.eq(credentialId))
                                        .and(t.EXPIRES_AT.gt(currentOffsetDateTime()))
                                        .and(t.CONSUMED_AT.isNull()))
                        .returning(t.ID)
                        .fetchOne();
        if (consumed == null) throw unauthorized();
        return new AuthenticatedContext(
                null,
                null,
                humanNodeId,
                Map.of(
                        "credentialId",
                        credentialId.toString(),
                        "sessionId",
                        sessionId.toString(),
                        "tokenId",
                        jti.toString(),
                        "delegated",
                        true,
                        "oauthClientId",
                        oauthClientId,
                        "oauthGrantId",
                        grantId.toString(),
                        "serviceClientId",
                        service.clientId()));
    }

    private JsonNode verify(String assertion) {
        try {
            String[] parts = assertion.split("\\.", -1);
            if (parts.length != 3) throw unauthorized();
            JsonNode header = mapper.readTree(decode(parts[0]));
            if (!JwtConstants.ALGORITHM_HS256.equals(header.path("alg").asText())
                    || !JwtConstants.TYPE_JWT.equals(header.path("typ").asText()))
                throw unauthorized();
            byte[] expected = sign(parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
            byte[] supplied = parts[2].getBytes(StandardCharsets.US_ASCII);
            if (!MessageDigest.isEqual(expected, supplied)) throw unauthorized();
            return mapper.readTree(decode(parts[1]));
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (Exception exception) {
            throw unauthorized();
        }
    }

    private UUID uuid(JsonNode claims, String name) {
        try {
            return UUID.fromString(claims.path(name).asText());
        } catch (RuntimeException exception) {
            throw unauthorized();
        }
    }

    private String encode(JsonNode node) {
        try {
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(mapper.writeValueAsBytes(node));
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot encode delegated HUMAN assertion", exception);
        }
    }

    private byte[] decode(String value) {
        return Base64.getUrlDecoder().decode(value);
    }

    private String sign(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey, "HmacSHA256"));
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(mac.doFinal(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot sign delegated HUMAN assertion", exception);
        }
    }

    private String hash(String value) {
        try {
            return java.util.HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot hash delegated HUMAN assertion", exception);
        }
    }

    /**
     * 删除 {@code expires_at < cutoff} 的断言行（含已消费），单批最多 {@code limit} 条（ADR-0158）。
     *
     * @return 实际删除行数
     */
    @Transactional
    public int purgeExpired(OffsetDateTime cutoff, int limit) {
        if (cutoff == null) throw new IllegalArgumentException("cutoff is required");
        if (limit < 1 || limit > 5_000) throw new IllegalArgumentException("limit must be 1..5000");
        var t = FW_AUTH_GATE_DELEGATED_HUMAN_ASSERTION;
        var ids =
                dsl.select(t.ID)
                        .from(t)
                        .where(t.EXPIRES_AT.lt(cutoff))
                        .orderBy(t.EXPIRES_AT.asc())
                        .limit(limit);
        return dsl.deleteFrom(t).where(t.ID.in(ids)).execute();
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Invalid, expired, or already consumed delegated HUMAN assertion");
    }

    public record IssuedAssertion(String authorization, long expiresIn) {}

    private void requireBoundClaims(JsonNode claims, AuthenticatedContext service, long now) {
        if (!ISSUER.equals(claims.path("iss").asText())
                || !gateAudience.equals(claims.path("aud").asText())
                || !JwtConstants.TOKEN_USE_DELEGATED_HUMAN.equals(claims.path("token_use").asText())
                || claims.path("iat").asLong(0) > now + 5
                || claims.path("exp").asLong(0) <= now
                || claims.path("exp").asLong(0) - claims.path("iat").asLong(0) > TTL_SECONDS
                || claims.path("jti").asText().isBlank()
                || !service.clientId().equals(claims.path("service_client_id").asText())
                || !service.serviceNodeId()
                        .toString()
                        .equals(claims.path("service_node_id").asText())) throw unauthorized();
    }
}
