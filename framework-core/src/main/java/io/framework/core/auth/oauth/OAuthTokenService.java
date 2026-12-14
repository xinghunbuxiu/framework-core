package io.framework.core.auth.oauth;

import io.framework.core.jooq.Tables;
import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_CREDENTIAL;
import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static io.framework.core.jooq.Tables.FW_NODE;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.core.auth.human.HumanCredentialStatus;
import io.framework.core.auth.human.HumanSessionStatus;
import io.framework.core.node.NodeStatus;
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
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.val;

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

        var t = Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.as("t");
        var g = Tables.FW_AUTH_OAUTH_GRANT.as("g");
        var c = Tables.FW_AUTH_OAUTH_CLIENT.as("c");
        var s = FW_AUTH_HUMAN_SESSION.as("s");
        var hc = FW_AUTH_HUMAN_CREDENTIAL.as("hc");
        var n = FW_NODE.as("n");

        
        
        
        
        
        
        
        
        

        
        
        

        
        

        
        
        
        
        
        
        

        
        
        
        

        
        
        

        Record row = dsl.select(
                t.CLIENT_ID, t.HUMAN_NODE_ID, t.HUMAN_SESSION_ID, t.RESOURCE_URI, t.SCOPES,
                t.EXPIRES_AT.as("token_expires_at"), t.REVOKED_AT,
                g.STATUS.as("grant_status"), g.EXPIRES_AT.as("grant_expires_at"),
                c.STATUS.as("client_status"), s.STATUS.as("session_status"),
                s.EXPIRES_AT.as("session_expires_at"),
                hc.STATUS.as("credential_status"), hc.REVISION.as("current_credential_revision"),
                n.STATUS.as("identity_status"), n.REVISION.as("current_identity_revision"),
                s.CREDENTIAL_REVISION, s.IDENTITY_REVISION)
            .from(t)
            .join(g).on(g.ID.eq(t.GRANT_ID))
            .join(c).on(c.CLIENT_ID.eq(t.CLIENT_ID))
            .join(s).on(s.ID.eq(t.HUMAN_SESSION_ID).and(s.HUMAN_IDENTITY_NODE_ID.eq(t.HUMAN_NODE_ID)))
            .join(hc).on(hc.ID.eq(s.HUMAN_CREDENTIAL_ID).and(hc.HUMAN_IDENTITY_NODE_ID.eq(s.HUMAN_IDENTITY_NODE_ID)))
            .join(n).on(n.ID.eq(s.HUMAN_IDENTITY_NODE_ID))
            .where(t.TOKEN_HASH.eq(hash(accessToken)))
            .fetchOne();
        if (row == null) return TokenIntrospection.inactive();

        OffsetDateTime now = OffsetDateTime.now();
        boolean active = row.get(t.REVOKED_AT) == null
            && row.get("token_expires_at", OffsetDateTime.class).isAfter(now)
            && OAuthGrantStatus.ACTIVE.matches(row.get("grant_status", String.class))
            && row.get("grant_expires_at", OffsetDateTime.class).isAfter(now)
            && OAuthClientStatus.ACTIVE.matches(row.get("client_status", String.class))
            && HumanSessionStatus.ACTIVE.matches(row.get("session_status", String.class))
            && row.get("session_expires_at", OffsetDateTime.class).isAfter(now)
            && HumanCredentialStatus.ACTIVE.matches(row.get("credential_status", String.class))
            && NodeStatus.ACTIVE.code().equals(row.get("identity_status", String.class))
            && row.get(s.CREDENTIAL_REVISION).longValue()
                == row.get("current_credential_revision", Long.class).longValue()
            && row.get(s.IDENTITY_REVISION).longValue()
                == row.get("current_identity_revision", Long.class).longValue()
            && expectedResource.equals(row.get(t.RESOURCE_URI));
        if (!active) return TokenIntrospection.inactive();

        List<String> scopes = readScopes(row.get(t.SCOPES));
        return new TokenIntrospection(true, row.get(t.CLIENT_ID),
            row.get(t.HUMAN_NODE_ID).toString(),
            row.get(t.HUMAN_SESSION_ID).toString(),
            row.get(t.RESOURCE_URI), String.join(" ", scopes),
            row.get("token_expires_at", OffsetDateTime.class).toEpochSecond());
    }

    @Transactional
    public TokenResponse exchangeAuthorizationCode(TokenRequest request, String authorizationHeader) {
        requireGrantType(request, OAuthCodes.GRANT_AUTHORIZATION_CODE);
        ClientAuthentication authentication = authenticateClient(request.clientId(), authorizationHeader);
        OAuthClientDtos.ClientView client = authentication.client();
        if (!client.grantTypes().contains(OAuthCodes.GRANT_AUTHORIZATION_CODE))
            throw unauthorized();

        if (request.code() == null || request.code().isBlank()
            || request.redirectUri() == null || request.resource() == null
            || !validVerifier(request.codeVerifier()))
            throw badRequest("Authorization code, redirect_uri, resource, and PKCE verifier are required");

        Record code = dsl.select(
                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.ID, Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.GRANT_ID, Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CLIENT_ID, Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.REDIRECT_URI, Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_CHALLENGE,
                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_CHALLENGE_METHOD, Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.RESOURCE_URI, Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.SCOPES, Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.EXPIRES_AT, Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CONSUMED_AT)
            .from(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE)
            .where(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_HASH.eq(hash(request.code())))
            .forUpdate()
            .fetchOne();
        if (code == null || code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CONSUMED_AT) != null
            || !code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.EXPIRES_AT).isAfter(OffsetDateTime.now())
            || !client.clientId().equals(code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CLIENT_ID))
            || !request.redirectUri().equals(code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.REDIRECT_URI))
            || !request.resource().equals(code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.RESOURCE_URI)))
            throw unauthorized();

        String expectedChallenge = code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_CHALLENGE);
        String actualChallenge = pkceChallenge(request.codeVerifier());
        if (!OAuthCodes.PKCE_S256.equals(code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_CHALLENGE_METHOD))
            || !MessageDigest.isEqual(expectedChallenge.getBytes(StandardCharsets.US_ASCII),
                actualChallenge.getBytes(StandardCharsets.US_ASCII)))
            throw unauthorized();

        GrantContext grant = activeGrant(code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.GRANT_ID), client.clientId(),
            request.resource());
        int consumed = dsl.update(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE)
            .set(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CONSUMED_AT, currentOffsetDateTime())
            .where(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.ID.eq(code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.ID))
                .and(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CONSUMED_AT.isNull())
                .and(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.EXPIRES_AT.gt(currentOffsetDateTime())))
            .execute();
        if (consumed != 1) throw unauthorized();

        List<String> scopes = readScopes(code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.SCOPES));
        return issueTokens(grant, scopes, null);
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public TokenResponse refresh(TokenRequest request, String authorizationHeader) {
        requireGrantType(request, OAuthCodes.GRANT_REFRESH_TOKEN);
        ClientAuthentication authentication = authenticateClient(request.clientId(), authorizationHeader);
        OAuthClientDtos.ClientView client = authentication.client();
        if (!client.grantTypes().contains(OAuthCodes.GRANT_REFRESH_TOKEN))
            throw unauthorized();
        if (request.refreshToken() == null || request.refreshToken().isBlank()
            || request.resource() == null)
            throw badRequest("refresh_token and resource are required");

        Record token = dsl.select(
                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.FAMILY_ID, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.GRANT_ID, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CLIENT_ID,
                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_NODE_ID, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_SESSION_ID, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.EXPIRES_AT,
                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REPLACED_BY_ID)
            .from(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
            .where(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.TOKEN_HASH.eq(hash(request.refreshToken())))
            .forUpdate()
            .fetchOne();
        if (token == null) throw unauthorized();

        UUID grantId = token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.GRANT_ID);
        UUID familyId = token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.FAMILY_ID);
        if (token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT) != null
            || token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REPLACED_BY_ID) != null) {
            revokeGrantAndFamily(grantId, familyId);
            emitAuth("OAUTH", "REFRESH_REUSE", RuntimeEventRecorder.Outcome.REJECTED,
                "REFRESH_REUSE_DETECTED", null, HttpStatus.UNAUTHORIZED.value(),
                "OAuth refresh token reuse revoked grant family");
            throw unauthorized();
        }
        if (token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT) != null
            || !token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.EXPIRES_AT).isAfter(OffsetDateTime.now())
            || !client.clientId().equals(token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CLIENT_ID)))
            throw unauthorized();

        GrantContext grant = activeGrant(grantId, client.clientId(), request.resource());
        UUID replacementId = UUID.randomUUID();
        String replacementRefresh = randomToken(48);
        List<String> scopes = readScopes(grant.scopes());
        TokenResponse response = issueTokens(grant, scopes, new RefreshReplacement(
            replacementId, familyId, replacementRefresh));

        // Insert the replacement first because replaced_by_id is protected by an immediate FK.
        int consumed = dsl.update(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
            .set(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT, currentOffsetDateTime())
            .set(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REPLACED_BY_ID, replacementId)
            .where(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID.eq(token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID))
                .and(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT.isNull())
                .and(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT.isNull()))
            .execute();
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

        dsl.insertInto(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN)
            .columns(
                Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.ID, Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.TOKEN_HASH, Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.GRANT_ID, Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.CLIENT_ID,
                Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_NODE_ID, Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_SESSION_ID, Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.RESOURCE_URI,
                Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.SCOPES, Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.EXPIRES_AT)
            .values(
                UUID.randomUUID(), hash(accessToken), grant.grantId(), grant.clientId(),
                grant.humanNodeId(), grant.humanSessionId(), grant.resourceUri(),
                JSONB.valueOf(json(scopes)),
                OffsetDateTime.now().plusSeconds(expiresIn))
            .execute();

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

        var g = Tables.FW_AUTH_OAUTH_GRANT.as("g");
        
        
        
        int refreshInserted = dsl.insertInto(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
            .columns(
                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.TOKEN_HASH, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.FAMILY_ID, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.GRANT_ID,
                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CLIENT_ID, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_NODE_ID, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_SESSION_ID, Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.EXPIRES_AT)
            .select(select(
                    val(refreshId),
                    val(hash(refreshToken)),
                    val(familyId),
                    val(grant.grantId()),
                    val(grant.clientId()),
                    val(grant.humanNodeId()),
                    val(grant.humanSessionId()),
                    g.EXPIRES_AT)
                .from(g)
                .where(g.ID.eq(grant.grantId())
                    .and(g.STATUS.eq(OAuthGrantStatus.ACTIVE.code()))))
            .execute();
        if (refreshInserted != 1)
            throw new IllegalStateException("OAuth refresh token could not be persisted for the active grant");

        return new TokenResponse(accessToken, OAuthCodes.TOKEN_TYPE_BEARER, expiresIn, refreshToken,
            String.join(" ", scopes), grant.resourceUri());
    }

    private GrantContext activeGrant(UUID grantId, String clientId, String resourceUri) {
        var g = Tables.FW_AUTH_OAUTH_GRANT.as("g");
        var s = FW_AUTH_HUMAN_SESSION.as("s");
        
        
        
        
        
        
        
        
        
        
        
        

        Record row = dsl.select(
                g.ID, g.CLIENT_ID, g.HUMAN_NODE_ID, g.HUMAN_SESSION_ID, g.RESOURCE_URI, g.SCOPES, g.EXPIRES_AT)
            .from(g)
            .join(s).on(s.ID.eq(g.HUMAN_SESSION_ID).and(s.HUMAN_IDENTITY_NODE_ID.eq(g.HUMAN_NODE_ID)))
            .where(g.ID.eq(grantId)
                .and(g.CLIENT_ID.eq(clientId))
                .and(g.RESOURCE_URI.eq(resourceUri))
                .and(g.STATUS.eq(OAuthGrantStatus.ACTIVE.code()))
                .and(g.EXPIRES_AT.gt(currentOffsetDateTime()))
                .and(s.STATUS.eq(HumanSessionStatus.ACTIVE.code()))
                .and(s.EXPIRES_AT.gt(currentOffsetDateTime())))
            .fetchOne();
        if (row == null) throw unauthorized();
        OffsetDateTime expiresAt = row.get(g.EXPIRES_AT);
        long remainingSeconds = Duration.between(OffsetDateTime.now(), expiresAt).getSeconds();
        return new GrantContext(row.get(g.ID), row.get(g.CLIENT_ID),
            row.get(g.HUMAN_NODE_ID), row.get(g.HUMAN_SESSION_ID),
            row.get(g.RESOURCE_URI), row.get(g.SCOPES),
            expiresAt, remainingSeconds);
    }

    /**
     * Hard-revokes every OAuth grant and credential bound to a HUMAN browser session.
     * Used when the HUMAN session family is torn down (logout, refresh reuse, explicit revoke).
     */
    @Transactional
    public int revokeGrantsBoundToHumanSession(UUID humanSessionId) {
        if (humanSessionId == null) return 0;
        int grants = dsl.update(Tables.FW_AUTH_OAUTH_GRANT)
            .set(Tables.FW_AUTH_OAUTH_GRANT.STATUS, OAuthGrantStatus.REVOKED.code())
            .set(Tables.FW_AUTH_OAUTH_GRANT.REVOKED_AT, currentOffsetDateTime())
            .where(Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID.eq(humanSessionId)
                .and(Tables.FW_AUTH_OAUTH_GRANT.STATUS.eq(OAuthGrantStatus.ACTIVE.code())))
            .execute();
        dsl.update(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN)
            .set(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT, currentOffsetDateTime())
            .where(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_SESSION_ID.eq(humanSessionId)
                .and(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT.isNull()))
            .execute();
        dsl.update(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
            .set(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT, currentOffsetDateTime())
            .where(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_SESSION_ID.eq(humanSessionId)
                .and(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT.isNull()))
            .execute();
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
        dsl.update(Tables.FW_AUTH_OAUTH_GRANT)
            .set(Tables.FW_AUTH_OAUTH_GRANT.STATUS, OAuthGrantStatus.REVOKED.code())
            .set(Tables.FW_AUTH_OAUTH_GRANT.REVOKED_AT, currentOffsetDateTime())
            .where(Tables.FW_AUTH_OAUTH_GRANT.ID.eq(grantId)
                .and(Tables.FW_AUTH_OAUTH_GRANT.STATUS.eq(OAuthGrantStatus.ACTIVE.code())))
            .execute();
        dsl.update(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN)
            .set(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT, currentOffsetDateTime())
            .where(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.GRANT_ID.eq(grantId)
                .and(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT.isNull()))
            .execute();
        dsl.update(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
            .set(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT, currentOffsetDateTime())
            .where(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.FAMILY_ID.eq(familyId)
                .and(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT.isNull()))
            .execute();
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
        String resourceUri, JSONB scopes, OffsetDateTime grantExpiresAt,
        long remainingSeconds
    ) {}
}
