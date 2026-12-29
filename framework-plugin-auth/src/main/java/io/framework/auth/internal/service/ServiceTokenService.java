package io.framework.auth.internal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.CallerAppLookup;
import io.framework.api.app.CallerApps;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.JwtConstants;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ServiceTokenService implements io.framework.api.security.ServiceAuthentication {

    private static final Logger LOGGER = LoggerFactory.getLogger(ServiceTokenService.class);

    private static final String ISSUER = "framework-core";

    private static final long TTL_SECONDS = 300;

    private final ServiceCredentialService credentials;

    private final CallerAppLookup callerApps;

    private final ObjectMapper mapper;

    private final byte[] signingKey;

    private final String gateAudience;

    private final SecureRandom random = new SecureRandom();

    public ServiceTokenService(
            ServiceCredentialService credentials,
            CallerAppLookup callerApps,
            ObjectMapper mapper,
            @Value("${framework.auth.service-token-signing-secret:}") String secret,
            @Value("${framework.auth.gate-audience-uri:}") String gateAudience) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "framework.auth.service-token-signing-secret must contain at least 32 bytes");
        }
        String audience = gateAudience == null ? "" : gateAudience.trim();
        if (audience.isBlank()) {
            throw new IllegalStateException(
                    "framework.auth.gate-audience-uri must be configured for this deployment");
        }
        this.credentials = credentials;
        this.callerApps = Objects.requireNonNull(callerApps, "callerApps");
        this.mapper = mapper;
        this.signingKey = secret.getBytes(StandardCharsets.UTF_8);
        this.gateAudience = audience;
    }

    public TokenIssue issue(String clientId, String clientSecret) {
        ServiceCredentialDtos.CredentialPrincipal p =
                credentials.authenticate(clientId, clientSecret);
        long now = Instant.now().getEpochSecond();
        String jti = randomId();
        var header =
                mapper.createObjectNode()
                        .put("alg", JwtConstants.ALGORITHM_HS256)
                        .put("typ", JwtConstants.TYPE_JWT);
        var claims =
                mapper.createObjectNode()
                        .put("iss", ISSUER)
                        .put("aud", gateAudience)
                        .put("sub", p.identityNodeId().toString())
                        .put("app", p.appNodeId().toString())
                        .put("iid", p.instanceNodeId().toString())
                        .put("cid", p.credentialId().toString())
                        .put("client_id", p.clientId())
                        .put("cr", p.credentialRevision())
                        .put("ar", p.appRevision())
                        .put("ir", p.instanceRevision())
                        .put("sr", p.identityRevision())
                        .put("token_use", JwtConstants.TOKEN_USE_SERVICE_ACCESS)
                        .put("iat", now)
                        .put("exp", now + TTL_SECONDS)
                        .put("jti", jti);
        String unsigned = encode(header) + "." + encode(claims);
        return new TokenIssue(unsigned + "." + sign(unsigned), "Bearer", TTL_SECONDS);
    }

    public AuthenticatedContext validate(String bearerToken) {
        try {
            String token =
                    bearerToken.startsWith("Bearer ") ? bearerToken.substring(7) : bearerToken;
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3) throw unauthorized();
            JsonNode header = mapper.readTree(decode(parts[0]));
            if (!JwtConstants.ALGORITHM_HS256.equals(header.path("alg").asText())
                    || !JwtConstants.TYPE_JWT.equals(header.path("typ").asText()))
                throw unauthorized();
            byte[] expected = sign((parts[0] + "." + parts[1])).getBytes(StandardCharsets.US_ASCII);
            byte[] supplied = parts[2].getBytes(StandardCharsets.US_ASCII);
            if (!MessageDigest.isEqual(expected, supplied)) throw unauthorized();
            JsonNode c = mapper.readTree(decode(parts[1]));
            long now = Instant.now().getEpochSecond();
            JsonNode aud = c.get("aud");
            if (aud == null
                    || !aud.isTextual()
                    || !gateAudience.equals(aud.asText())
                    || !ISSUER.equals(c.path("iss").asText())
                    || !JwtConstants.TOKEN_USE_SERVICE_ACCESS.equals(c.path("token_use").asText())
                    || c.path("iat").asLong(0) > now + 30
                    || c.path("exp").asLong(0) <= now
                    || c.path("jti").asText().isBlank()) throw unauthorized();
            UUID credentialId = UUID.fromString(c.path("cid").asText());
            ServiceCredentialDtos.CredentialPrincipal current =
                    credentials.validateTokenCredential(credentialId);
            requireCurrentPrincipal(c, current);
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.put(CallerApps.ATTR_APP_NODE_ID, current.appNodeId().toString());
            attributes.put("instanceNodeId", current.instanceNodeId().toString());
            attributes.put("credentialId", current.credentialId().toString());
            attributes.put("tokenId", c.path("jti").asText());
            callerApps
                    .find(current.appNodeId())
                    .ifPresent(
                            caller ->
                                    attributes.put(
                                            CallerApps.ATTR_APP_CODE, caller.ownerAppCode()));
            return new AuthenticatedContext(
                    current.clientId(), current.identityNodeId(), null, attributes);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.warn(
                    "Rejected SERVICE access token during validation: {}",
                    e.getClass().getSimpleName());
            throw unauthorized();
        }
    }

    private String encode(JsonNode node) {
        try {
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(mapper.writeValueAsBytes(node));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot encode service token", e);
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
        } catch (Exception e) {
            throw new IllegalStateException("Cannot sign service token", e);
        }
    }

    private String randomId() {
        byte[] bytes = new byte[18];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "Invalid or expired SERVICE access token");
    }

    private void requireCurrentPrincipal(
            JsonNode c, ServiceCredentialDtos.CredentialPrincipal current) {
        if (!current.identityNodeId().equals(UUID.fromString(c.path("sub").asText()))
                || !current.appNodeId().equals(UUID.fromString(c.path("app").asText()))
                || !current.instanceNodeId().equals(UUID.fromString(c.path("iid").asText()))
                || !current.clientId().equals(c.path("client_id").asText())
                || current.credentialRevision() != c.path("cr").asLong(-1)
                || current.appRevision() != c.path("ar").asLong(-1)
                || current.instanceRevision() != c.path("ir").asLong(-1)
                || current.identityRevision() != c.path("sr").asLong(-1)) throw unauthorized();
    }
}
