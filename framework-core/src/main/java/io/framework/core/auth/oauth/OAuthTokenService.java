package io.framework.core.auth.oauth;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.core.observability.RuntimeEventRecorder;
import io.framework.core.observability.context.CorrelationContext;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class OAuthTokenService {
    private static final long ACCESS_TOKEN_TTL_SECONDS = 300;

    private final DSLContext dsl;
    private final OAuthClientService clients;
    private final ObjectMapper mapper;
    private final SecureRandom random = new SecureRandom();
    @Autowired(required = false)
    private RuntimeEventRecorder runtimeEvents;

    public OAuthTokenService(DSLContext dsl, OAuthClientService clients, ObjectMapper mapper) {
        this.dsl = dsl;
        this.clients = clients;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public TokenIntrospection introspect(String accessToken, String expectedResource) {
        if (accessToken == null || accessToken.isBlank()
            || expectedResource == null || expectedResource.isBlank())
            return TokenIntrospection.inactive();

        Record row = dsl.fetchOne("""
            SELECT t.client_id,t.human_node_id,t.human_session_id,t.resource_uri,
                   t.scopes,t.expires_at AS token_expires_at,t.revoked_at,
                   g.status AS grant_status,g.expires_at AS grant_expires_at,
                   c.status AS client_status,s.status AS session_status,s.expires_at AS session_expires_at,
                   hc.status AS credential_status,hc.revision AS current_credential_revision,
                   n.status AS identity_status,n.revision AS current_identity_revision,
                   s.credential_revision,s.identity_revision
            FROM fw_auth_oauth_access_token t
            JOIN fw_auth_oauth_grant g ON g.id=t.grant_id
            JOIN fw_auth_oauth_client c ON c.client_id=t.client_id
            JOIN fw_auth_human_session s ON s.id=t.human_session_id
              AND s.human_identity_node_id=t.human_node_id
            JOIN fw_auth_human_credential hc ON hc.id=s.human_credential_id
              AND hc.human_identity_node_id=s.human_identity_node_id
            JOIN fw_node n ON n.id=s.human_identity_node_id
            WHERE t.token_hash=?
            """, hash(accessToken));
        if (row == null) return TokenIntrospection.inactive();

        java.time.OffsetDateTime now = java.time.OffsetDateTime.now();
        boolean active = row.get("revoked_at", java.time.OffsetDateTime.class) == null
            && row.get("token_expires_at", java.time.OffsetDateTime.class).isAfter(now)
            && "ACTIVE".equals(row.get("grant_status", String.class))
            && row.get("grant_expires_at", java.time.OffsetDateTime.class).isAfter(now)
            && "ACTIVE".equals(row.get("client_status", String.class))
            && "ACTIVE".equals(row.get("session_status", String.class))
            && row.get("session_expires_at", java.time.OffsetDateTime.class).isAfter(now)
            && "ACTIVE".equals(row.get("credential_status", String.class))
            && "ACTIVE".equals(row.get("identity_status", String.class))
            && row.get("credential_revision", Long.class).longValue()
                == row.get("current_credential_revision", Long.class).longValue()
            && row.get("identity_revision", Long.class).longValue()
                == row.get("current_identity_revision", Long.class).longValue()
            && expectedResource.equals(row.get("resource_uri", String.class));
        if (!active) return TokenIntrospection.inactive();

        List<String> scopes = readScopes(row.get("scopes", JSONB.class));
        return new TokenIntrospection(true, row.get("client_id", String.class),
            row.get("human_node_id", UUID.class).toString(),
            row.get("human_session_id", UUID.class).toString(),
            row.get("resource_uri", String.class), String.join(" ", scopes),
            row.get("token_expires_at", java.time.OffsetDateTime.class).toEpochSecond());
    }

    @Transactional
    public TokenResponse exchangeAuthorizationCode(TokenRequest request, String authorizationHeader) {
        requireGrantType(request, "authorization_code");
        ClientAuthentication authentication = authenticateClient(request.clientId(), authorizationHeader);
        OAuthClientDtos.ClientView client = authentication.client();
        if (!client.grantTypes().contains("authorization_code"))
            throw unauthorized();

        if (request.code() == null || request.code().isBlank()
            || request.redirectUri() == null || request.resource() == null
            || !validVerifier(request.codeVerifier()))
            throw badRequest("Authorization code, redirect_uri, resource, and PKCE verifier are required");

        Record code = dsl.fetchOne("""
            SELECT id,grant_id,client_id,redirect_uri,code_challenge,code_challenge_method,
                   resource_uri,scopes,expires_at,consumed_at
            FROM fw_auth_oauth_authorization_code
            WHERE code_hash=?
            FOR UPDATE
            """, hash(request.code()));
        if (code == null || code.get("consumed_at", java.time.OffsetDateTime.class) != null
            || !code.get("expires_at", java.time.OffsetDateTime.class).isAfter(java.time.OffsetDateTime.now())
            || !client.clientId().equals(code.get("client_id", String.class))
            || !request.redirectUri().equals(code.get("redirect_uri", String.class))
            || !request.resource().equals(code.get("resource_uri", String.class)))
            throw unauthorized();

        String expectedChallenge = code.get("code_challenge", String.class);
        String actualChallenge = pkceChallenge(request.codeVerifier());
        if (!"S256".equals(code.get("code_challenge_method", String.class))
            || !MessageDigest.isEqual(expectedChallenge.getBytes(StandardCharsets.US_ASCII),
                actualChallenge.getBytes(StandardCharsets.US_ASCII)))
            throw unauthorized();

        GrantContext grant = activeGrant(code.get("grant_id", UUID.class), client.clientId(),
            request.resource());
        int consumed = dsl.execute("""
            UPDATE fw_auth_oauth_authorization_code
            SET consumed_at=CURRENT_TIMESTAMP
            WHERE id=? AND consumed_at IS NULL AND expires_at>CURRENT_TIMESTAMP
            """, code.get("id", UUID.class));
        if (consumed != 1) throw unauthorized();

        List<String> scopes = readScopes(code.get("scopes", JSONB.class));
        return issueTokens(grant, scopes, null);
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public TokenResponse refresh(TokenRequest request, String authorizationHeader) {
        requireGrantType(request, "refresh_token");
        ClientAuthentication authentication = authenticateClient(request.clientId(), authorizationHeader);
        OAuthClientDtos.ClientView client = authentication.client();
        if (!client.grantTypes().contains("refresh_token"))
            throw unauthorized();
        if (request.refreshToken() == null || request.refreshToken().isBlank()
            || request.resource() == null)
            throw badRequest("refresh_token and resource are required");

        Record token = dsl.fetchOne("""
            SELECT id,family_id,grant_id,client_id,human_node_id,human_session_id,
                   expires_at,consumed_at,revoked_at,replaced_by_id
            FROM fw_auth_oauth_refresh_token
            WHERE token_hash=?
            FOR UPDATE
            """, hash(request.refreshToken()));
        if (token == null) throw unauthorized();

        UUID grantId = token.get("grant_id", UUID.class);
        UUID familyId = token.get("family_id", UUID.class);
        if (token.get("consumed_at", java.time.OffsetDateTime.class) != null
            || token.get("replaced_by_id", UUID.class) != null) {
            revokeGrantAndFamily(grantId, familyId);
            emitAuth("OAUTH", "REFRESH_REUSE", RuntimeEventRecorder.Outcome.REJECTED,
                "REFRESH_REUSE_DETECTED", null, HttpStatus.UNAUTHORIZED.value(),
                "OAuth refresh token reuse revoked grant family");
            throw unauthorized();
        }
        if (token.get("revoked_at", java.time.OffsetDateTime.class) != null
            || !token.get("expires_at", java.time.OffsetDateTime.class).isAfter(java.time.OffsetDateTime.now())
            || !client.clientId().equals(token.get("client_id", String.class)))
            throw unauthorized();

        GrantContext grant = activeGrant(grantId, client.clientId(), request.resource());
        UUID replacementId = UUID.randomUUID();
        String replacementRefresh = randomToken(48);
        List<String> scopes = readScopes(grant.scopes());
        TokenResponse response = issueTokens(grant, scopes, new RefreshReplacement(
            replacementId, familyId, replacementRefresh));

        // Insert the replacement first because replaced_by_id is protected by an immediate FK.
        int consumed = dsl.execute("""
            UPDATE fw_auth_oauth_refresh_token
            SET consumed_at=CURRENT_TIMESTAMP,replaced_by_id=?
            WHERE id=? AND consumed_at IS NULL AND revoked_at IS NULL
            """, replacementId, token.get("id", UUID.class));
        if (consumed != 1) {
            revokeGrantAndFamily(grantId, familyId);
            throw unauthorized();
        }
        return response;
    }

    private TokenResponse issueTokens(GrantContext grant, List<String> scopes,
        RefreshReplacement replacement) {
        String accessToken = randomToken(32);
        long expiresIn = Math.min(ACCESS_TOKEN_TTL_SECONDS, grant.remainingSeconds());
        if (expiresIn < 1) throw unauthorized();

        dsl.execute("""
            INSERT INTO fw_auth_oauth_access_token
              (id,token_hash,grant_id,client_id,human_node_id,human_session_id,
               resource_uri,scopes,expires_at)
            VALUES (?,?,?,?,?,?,?,?::jsonb,
                    CURRENT_TIMESTAMP + (? * INTERVAL '1 second'))
            """, UUID.randomUUID(), hash(accessToken), grant.grantId(), grant.clientId(),
            grant.humanNodeId(), grant.humanSessionId(), grant.resourceUri(),
            json(scopes), expiresIn);

        String refreshToken;
        UUID refreshId;
        UUID familyId;
        if (replacement == null) {
            refreshToken = randomToken(48);
            refreshId = UUID.randomUUID();
            familyId = UUID.randomUUID();
        } else {
            refreshToken = replacement.refreshToken();
            refreshId = replacement.id();
            familyId = replacement.familyId();
        }
        int refreshInserted = dsl.execute("""
            INSERT INTO fw_auth_oauth_refresh_token
              (id,token_hash,family_id,grant_id,client_id,human_node_id,human_session_id,expires_at)
            SELECT ?,?,?,?,?,?,?,g.expires_at
            FROM fw_auth_oauth_grant g
            WHERE g.id=? AND g.status='ACTIVE'
            """, refreshId, hash(refreshToken), familyId, grant.grantId(), grant.clientId(),
            grant.humanNodeId(), grant.humanSessionId(), grant.grantId());
        if (refreshInserted != 1)
            throw new IllegalStateException("OAuth refresh token could not be persisted for the active grant");

        return new TokenResponse(accessToken, "Bearer", expiresIn, refreshToken,
            String.join(" ", scopes), grant.resourceUri());
    }

    private GrantContext activeGrant(UUID grantId, String clientId, String resourceUri) {
        Record row = dsl.fetchOne("""
            SELECT g.id,g.client_id,g.human_node_id,g.human_session_id,g.resource_uri,g.scopes,
                   g.expires_at,
                   FLOOR(EXTRACT(EPOCH FROM (g.expires_at-CURRENT_TIMESTAMP)))::bigint AS remaining_seconds
            FROM fw_auth_oauth_grant g
            JOIN fw_auth_human_session s ON s.id=g.human_session_id
              AND s.human_identity_node_id=g.human_node_id
            WHERE g.id=? AND g.client_id=? AND g.resource_uri=?
              AND g.status='ACTIVE' AND g.expires_at>CURRENT_TIMESTAMP
              AND s.status='ACTIVE' AND s.expires_at>CURRENT_TIMESTAMP
            """, grantId, clientId, resourceUri);
        if (row == null) throw unauthorized();
        return new GrantContext(row.get("id", UUID.class), row.get("client_id", String.class),
            row.get("human_node_id", UUID.class), row.get("human_session_id", UUID.class),
            row.get("resource_uri", String.class), row.get("scopes", JSONB.class),
            row.get("expires_at", java.time.OffsetDateTime.class),
            row.get("remaining_seconds", Long.class));
    }

    /**
     * Hard-revokes every OAuth grant and credential bound to a HUMAN browser session.
     * Used when the HUMAN session family is torn down (logout, refresh reuse, explicit revoke).
     */
    @Transactional
    public int revokeGrantsBoundToHumanSession(UUID humanSessionId) {
        if (humanSessionId == null) return 0;
        int grants = dsl.execute("""
            UPDATE fw_auth_oauth_grant
            SET status='REVOKED',revoked_at=CURRENT_TIMESTAMP
            WHERE human_session_id=? AND status='ACTIVE'
            """, humanSessionId);
        dsl.execute("""
            UPDATE fw_auth_oauth_access_token
            SET revoked_at=CURRENT_TIMESTAMP
            WHERE human_session_id=? AND revoked_at IS NULL
            """, humanSessionId);
        dsl.execute("""
            UPDATE fw_auth_oauth_refresh_token
            SET revoked_at=CURRENT_TIMESTAMP
            WHERE human_session_id=? AND revoked_at IS NULL
            """, humanSessionId);
        if (grants > 0) {
            emitAuth("OAUTH", "GRANT_REVOKE_SESSION", RuntimeEventRecorder.Outcome.SUCCEEDED,
                "HUMAN_SESSION_TEARDOWN", null, null,
                "Revoked " + grants + " OAuth grant(s) bound to HUMAN session");
        }
        return grants;
    }

    private void emitAuth(String component, String operation, RuntimeEventRecorder.Outcome outcome,
                          String reasonCode, UUID humanNodeId, Integer httpStatus, String diagnostic) {
        if (runtimeEvents == null) return;
        runtimeEvents.recordAuthEvent(CorrelationContext.current(), component, operation, outcome,
            reasonCode, humanNodeId, null, httpStatus, diagnostic);
    }

    private void revokeGrantAndFamily(UUID grantId, UUID familyId) {
        dsl.execute("""
            UPDATE fw_auth_oauth_grant
            SET status='REVOKED',revoked_at=CURRENT_TIMESTAMP
            WHERE id=? AND status='ACTIVE'
            """, grantId);
        dsl.execute("""
            UPDATE fw_auth_oauth_access_token
            SET revoked_at=CURRENT_TIMESTAMP
            WHERE grant_id=? AND revoked_at IS NULL
            """, grantId);
        dsl.execute("""
            UPDATE fw_auth_oauth_refresh_token
            SET revoked_at=CURRENT_TIMESTAMP
            WHERE family_id=? AND revoked_at IS NULL
            """, familyId);
    }

    private ClientAuthentication authenticateClient(String bodyClientId, String authorizationHeader) {
        if (authorizationHeader != null && !authorizationHeader.isBlank()) {
            if (!authorizationHeader.startsWith("Basic ")) throw unauthorized();
            try {
                String decoded = new String(Base64.getDecoder().decode(authorizationHeader.substring(6).trim()),
                    StandardCharsets.UTF_8);
                int separator = decoded.indexOf(':');
                if (separator <= 0) throw unauthorized();
                String clientId = URLDecoder.decode(decoded.substring(0, separator), StandardCharsets.UTF_8);
                String secret = URLDecoder.decode(decoded.substring(separator + 1), StandardCharsets.UTF_8);
                if (bodyClientId != null && !bodyClientId.equals(clientId)) throw unauthorized();
                return new ClientAuthentication(
                    clients.authenticateTokenEndpointClient(clientId, secret));
            } catch (IllegalArgumentException exception) {
                throw unauthorized();
            }
        }
        if (bodyClientId == null || bodyClientId.isBlank()) throw unauthorized();
        return new ClientAuthentication(clients.authenticateTokenEndpointClient(bodyClientId, null));
    }

    private void requireGrantType(TokenRequest request, String expected) {
        if (request == null || !expected.equals(request.grantType()))
            throw badRequest("Unsupported grant_type");
    }

    private boolean validVerifier(String verifier) {
        return verifier != null && verifier.length() >= 43 && verifier.length() <= 128
            && verifier.matches("[A-Za-z0-9._~-]+");
    }

    private String pkceChallenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private List<String> readScopes(JSONB scopes) {
        try { return mapper.readValue(scopes.data(), new TypeReference<List<String>>() {}); }
        catch (Exception exception) { throw new IllegalStateException("Stored OAuth scopes are invalid", exception); }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (Exception exception) { throw new IllegalStateException("Cannot serialize OAuth scopes", exception); }
    }

    private String randomToken(int bytes) {
        byte[] value = new byte[bytes];
        random.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "OAuth token request is invalid");
    }

    public record TokenIntrospection(
        boolean active,
        String clientId,
        String subject,
        String sessionId,
        String resource,
        String scope,
        long expiresAt
    ) {
        static TokenIntrospection inactive() {
            return new TokenIntrospection(false, null, null, null, null, null, 0);
        }
    }

    public record TokenRequest(
        String grantType,
        String clientId,
        String code,
        String redirectUri,
        String codeVerifier,
        String refreshToken,
        String resource
    ) {}

    public record TokenResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        String refreshToken,
        String scope,
        String resource
    ) {}

    private record ClientAuthentication(OAuthClientDtos.ClientView client) {}
    private record RefreshReplacement(UUID id, UUID familyId, String refreshToken) {}
    private record GrantContext(
        UUID grantId, String clientId, UUID humanNodeId, UUID humanSessionId,
        String resourceUri, JSONB scopes, java.time.OffsetDateTime grantExpiresAt,
        long remainingSeconds
    ) {}
}
