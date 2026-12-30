package io.framework.auth.internal.human;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.JwtConstants;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class HumanTokenService implements io.framework.api.security.HumanAuthentication {
    private static final String ISSUER = "framework-core";
    private static final long TTL_SECONDS = 300;
    private final HumanSessionService sessions;
    private final HumanRefreshTokenService refreshTokens;
    private final ObjectMapper mapper;
    private final byte[] signingKey;
    private final SecureRandom random = new SecureRandom();

    public HumanTokenService(
            HumanSessionService sessions,
            HumanRefreshTokenService refreshTokens,
            ObjectMapper mapper,
            @Value("${framework.auth.service-token-signing-secret:}") String secret) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "Framework token signing secret must contain at least 32 bytes");
        }
        this.sessions = sessions;
        this.refreshTokens = refreshTokens;
        this.mapper = mapper;
        this.signingKey = secret.getBytes(StandardCharsets.UTF_8);
    }

    @Transactional
    public TokenIssue issue(io.framework.api.auth.HumanPrincipal principal) {
        UUID sessionId = sessions.create(principal);
        String refreshToken = refreshTokens.issue(sessionId);
        return issueAccess(principal, sessionId, refreshToken);
    }

    public TokenIssue refresh(String refreshToken) {
        HumanRefreshTokenService.Rotation rotation = refreshTokens.rotate(refreshToken);
        return issueAccess(rotation.principal(), rotation.sessionId(), rotation.refreshToken());
    }

    private TokenIssue issueAccess(
            io.framework.api.auth.HumanPrincipal principal, UUID sessionId, String refreshToken) {
        long now = Instant.now().getEpochSecond();
        var header =
                mapper.createObjectNode()
                        .put("alg", JwtConstants.ALGORITHM_HS256)
                        .put("typ", JwtConstants.TYPE_JWT);
        var claims =
                mapper.createObjectNode()
                        .put("iss", ISSUER)
                        .put("sub", principal.humanIdentityNodeId().toString())
                        .put("cid", principal.credentialId().toString())
                        .put("sid", sessionId.toString())
                        .put("cr", principal.credentialRevision())
                        .put("hr", principal.identityRevision())
                        .put("token_use", JwtConstants.TOKEN_USE_HUMAN_ACCESS)
                        .put("iat", now)
                        .put("exp", now + TTL_SECONDS)
                        .put("jti", randomId());
        String unsigned = encode(header) + "." + encode(claims);
        return new TokenIssue(
                unsigned + "." + sign(unsigned), "Bearer", TTL_SECONDS, sessionId, refreshToken);
    }

    public AuthenticatedContext validate(String bearerToken) {
        return verifySession(bearerToken).context();
    }

    /** Returns only authenticated identity/session IDs; authorization remains with Gate. */
    public HumanSessionInfo currentSession(String bearerToken) {
        VerifiedSession verified = verifySession(bearerToken);
        return new HumanSessionInfo(verified.context().humanNodeId(), verified.sessionId());
    }

    private VerifiedSession verifySession(String bearerToken) {
        try {
            if (bearerToken == null || bearerToken.isBlank()) throw unauthorized();
            String token =
                    bearerToken.startsWith("Bearer ") ? bearerToken.substring(7) : bearerToken;
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3) throw unauthorized();
            JsonNode header = mapper.readTree(decode(parts[0]));
            if (!JwtConstants.ALGORITHM_HS256.equals(header.path("alg").asText())
                    || !JwtConstants.TYPE_JWT.equals(header.path("typ").asText()))
                throw unauthorized();
            byte[] expected = sign(parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
            byte[] supplied = parts[2].getBytes(StandardCharsets.US_ASCII);
            if (!MessageDigest.isEqual(expected, supplied)) throw unauthorized();
            JsonNode c = mapper.readTree(decode(parts[1]));
            long now = Instant.now().getEpochSecond();
            if (!ISSUER.equals(c.path("iss").asText())
                    || !JwtConstants.TOKEN_USE_HUMAN_ACCESS.equals(c.path("token_use").asText())
                    || c.path("iat").asLong(0) > now + 30
                    || c.path("exp").asLong(0) <= now
                    || c.path("jti").asText().isBlank()) throw unauthorized();

            UUID sessionId = UUID.fromString(c.path("sid").asText());
            io.framework.api.auth.HumanPrincipal current = sessions.validate(sessionId);
            if (!current.humanIdentityNodeId().equals(UUID.fromString(c.path("sub").asText()))
                    || !current.credentialId().equals(UUID.fromString(c.path("cid").asText()))
                    || current.credentialRevision() != c.path("cr").asLong(-1)
                    || current.identityRevision() != c.path("hr").asLong(-1)) throw unauthorized();

            return new VerifiedSession(
                    new AuthenticatedContext(
                            null,
                            null,
                            current.humanIdentityNodeId(),
                            Map.of(
                                    "credentialId",
                                    current.credentialId().toString(),
                                    "sessionId",
                                    sessionId.toString(),
                                    "tokenId",
                                    c.path("jti").asText())),
                    sessionId);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (IllegalArgumentException | IOException e) {
            throw unauthorized();
        }
    }

    public void revokeRefreshSession(
            String refreshToken, HumanSessionAuditRepository.RevocationReason reason) {
        refreshTokens.revokePresentedToken(refreshToken, reason);
    }

    public void revokeSession(AuthenticatedContext context) {
        try {
            if (context == null || context.humanNodeId() == null) throw unauthorized();
            UUID sessionId = UUID.fromString(String.valueOf(context.attributes().get("sessionId")));
            refreshTokens.revokeForHumanLogout(sessionId, context.humanNodeId());
        } catch (IllegalArgumentException e) {
            throw unauthorized();
        }
    }

    private String encode(JsonNode node) {
        try {
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(mapper.writeValueAsBytes(node));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot encode HUMAN token", e);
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
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot sign HUMAN token", e);
        }
    }

    private String randomId() {
        byte[] bytes = new byte[18];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "Invalid or expired HUMAN access token");
    }

    public record TokenIssue(
            String accessToken,
            String tokenType,
            long expiresIn,
            UUID sessionId,
            String refreshToken) {}

    /** Self-session facts only, without credentials, Token IDs or inferred permissions. */
    public record HumanSessionInfo(UUID humanNodeId, UUID sessionId) {}

    private record VerifiedSession(AuthenticatedContext context, UUID sessionId) {}
}
