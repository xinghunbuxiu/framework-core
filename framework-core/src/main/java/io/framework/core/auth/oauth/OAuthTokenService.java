package io.framework.core.auth.oauth;

import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_CREDENTIAL;
import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static io.framework.core.jooq.Tables.FW_NODE;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.core.auth.human.HumanCredentialStatus;
import io.framework.core.auth.human.HumanSessionStatus;
import io.framework.core.observability.RuntimeEventRecorder;
import io.framework.core.observability.context.CorrelationContext;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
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

import static io.framework.core.auth.oauth.OAuthAuthTables.ACCESS_CLIENT_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.ACCESS_EXPIRES_AT;
import static io.framework.core.auth.oauth.OAuthAuthTables.ACCESS_GRANT_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.ACCESS_HUMAN_NODE_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.ACCESS_HUMAN_SESSION_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.ACCESS_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.ACCESS_RESOURCE_URI;
import static io.framework.core.auth.oauth.OAuthAuthTables.ACCESS_REVOKED_AT;
import static io.framework.core.auth.oauth.OAuthAuthTables.ACCESS_SCOPES;
import static io.framework.core.auth.oauth.OAuthAuthTables.ACCESS_TOKEN;
import static io.framework.core.auth.oauth.OAuthAuthTables.ACCESS_TOKEN_HASH;
import static io.framework.core.auth.oauth.OAuthAuthTables.AUTHORIZATION_CODE;
import static io.framework.core.auth.oauth.OAuthAuthTables.CLIENT;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_CHALLENGE;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_CHALLENGE_METHOD;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_CLIENT_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_CONSUMED_AT;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_EXPIRES_AT;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_GRANT_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_HASH;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_REDIRECT_URI;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_RESOURCE_URI;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_SCOPES;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_CLIENT_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_EXPIRES_AT;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_HUMAN_NODE_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_HUMAN_SESSION_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_RESOURCE_URI;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_REVOKED_AT;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_SCOPES;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_STATUS;
import static io.framework.core.auth.oauth.OAuthAuthTables.REFRESH_CLIENT_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.FW_AUTH_HUMAN_REFRESH_TOKEN.CONSUMED_AT;
import static io.framework.core.auth.oauth.OAuthAuthTables.FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT;
import static io.framework.core.auth.oauth.OAuthAuthTables.REFRESH_FAMILY_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.REFRESH_GRANT_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.REFRESH_HUMAN_NODE_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.REFRESH_HUMAN_SESSION_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.FW_AUTH_HUMAN_REFRESH_TOKEN.ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.FW_AUTH_HUMAN_REFRESH_TOKEN.REPLACED_BY_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.REFRESH_REVOKED_AT;
import static io.framework.core.auth.oauth.OAuthAuthTables.REFRESH_TOKEN;
import static io.framework.core.auth.oauth.OAuthAuthTables.FW_AUTH_HUMAN_REFRESH_TOKEN.TOKEN_HASH;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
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

        Table<?> t = ACCESS_TOKEN.as("t");
        Table<?> g = GRANT.as("g");
        Table<?> c = CLIENT.as("c");
        Table<?> s = FW_AUTH_HUMAN_SESSION.as("s");
        Table<?> hc = FW_AUTH_HUMAN_CREDENTIAL.as("hc");
        Table<?> n = FW_NODE.as("n");

        var tClientId = field(name("t", "client_id"), String.class);
        var tHumanNodeId = field(name("t", "human_node_id"), UUID.class);
        var tHumanSessionId = field(name("t", "human_session_id"), UUID.class);
        var tResourceUri = field(name("t", "resource_uri"), String.class);
        var tScopes = field(name("t", "scopes"), JSONB.class);
        var tExpiresAt = field(name("t", "expires_at"), OffsetDateTime.class);
        var tRevokedAt = field(name("t", "revoked_at"), OffsetDateTime.class);
        var tTokenHash = field(name("t", "token_hash"), String.class);
        var tGrantId = field(name("t", "grant_id"), UUID.class);

        var gId = field(name("g", "id"), UUID.class);
        var gStatus = field(name("g", "status"), String.class);
        var gExpiresAt = field(name("g", "expires_at"), OffsetDateTime.class);

        var cClientId = field(name("c", "client_id"), String.class);
        var cStatus = field(name("c", "status"), String.class);

        var sId = field(name("s", "id"), UUID.class);
        var sIdentityNodeId = field(name("s", "human_identity_node_id"), UUID.class);
        var sCredentialId = field(name("s", "human_credential_id"), UUID.class);
        var sStatus = field(name("s", "status"), String.class);
        var sExpiresAt = field(name("s", "expires_at"), OffsetDateTime.class);
        var sCredentialRevision = field(name("s", "credential_revision"), Long.class);
        var sIdentityRevision = field(name("s", "identity_revision"), Long.class);

        var hcId = field(name("hc", "id"), UUID.class);
        var hcIdentityNodeId = field(name("hc", "human_identity_node_id"), UUID.class);
        var hcStatus = field(name("hc", "status"), String.class);
        var hcRevision = field(name("hc", "revision"), Long.class);

        var nId = field(name("n", "id"), UUID.class);
        var nStatus = field(name("n", "status"), String.class);
        var nRevision = field(name("n", "revision"), Long.class);

        Record row = dsl.select(
                tClientId, tHumanNodeId, tHumanSessionId, tResourceUri, tScopes,
                tExpiresAt.as("token_expires_at"), tRevokedAt,
                gStatus.as("grant_status"), gExpiresAt.as("grant_expires_at"),
                cStatus.as("client_status"), sStatus.as("session_status"),
                sExpiresAt.as("session_expires_at"),
                hcStatus.as("credential_status"), hcRevision.as("current_credential_revision"),
                nStatus.as("identity_status"), nRevision.as("current_identity_revision"),
                sCredentialRevision, sIdentityRevision)
            .from(t)
            .join(g).on(gId.eq(tGrantId))
            .join(c).on(cClientId.eq(tClientId))
            .join(s).on(sId.eq(tHumanSessionId).and(sIdentityNodeId.eq(tHumanNodeId)))
            .join(hc).on(hcId.eq(sCredentialId).and(hcIdentityNodeId.eq(sIdentityNodeId)))
            .join(n).on(nId.eq(sIdentityNodeId))
            .where(tTokenHash.eq(hash(accessToken)))
            .fetchOne();
        if (row == null) return TokenIntrospection.inactive();

        OffsetDateTime now = OffsetDateTime.now();
        boolean active = row.get(tRevokedAt) == null
            && row.get("token_expires_at", OffsetDateTime.class).isAfter(now)
            && OAuthGrantStatus.ACTIVE.matches(row.get("grant_status", String.class))
            && row.get("grant_expires_at", OffsetDateTime.class).isAfter(now)
            && OAuthClientStatus.ACTIVE.matches(row.get("client_status", String.class))
            && HumanSessionStatus.ACTIVE.matches(row.get("session_status", String.class))
            && row.get("session_expires_at", OffsetDateTime.class).isAfter(now)
            && HumanCredentialStatus.ACTIVE.matches(row.get("credential_status", String.class))
            && NodeStatus.ACTIVE.code().equals(row.get("identity_status", String.class))
            && row.get(sCredentialRevision).longValue()
                == row.get("current_credential_revision", Long.class).longValue()
            && row.get(sIdentityRevision).longValue()
                == row.get("current_identity_revision", Long.class).longValue()
            && expectedResource.equals(row.get(tResourceUri));
        if (!active) return TokenIntrospection.inactive();

        List<String> scopes = readScopes(row.get(tScopes));
        return new TokenIntrospection(true, row.get(tClientId),
            row.get(tHumanNodeId).function toString() { [native code] }(),
            row.get(tHumanSessionId).function toString() { [native code] }(),
            row.get(tResourceUri), String.join(" ", scopes),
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
                CODE_ID, CODE_GRANT_ID, CODE_CLIENT_ID, CODE_REDIRECT_URI, CODE_CHALLENGE,
                CODE_CHALLENGE_METHOD, CODE_RESOURCE_URI, CODE_SCOPES, CODE_EXPIRES_AT, CODE_CONSUMED_AT)
            .from(AUTHORIZATION_CODE)
            .where(CODE_HASH.eq(hash(request.code())))
            .forUpdate()
            .fetchOne();
        if (code == null || code.get(CODE_CONSUMED_AT) != null
            || !code.get(CODE_EXPIRES_AT).isAfter(OffsetDateTime.now())
            || !client.clientId().equals(code.get(CODE_CLIENT_ID))
            || !request.redirectUri().equals(code.get(CODE_REDIRECT_URI))
            || !request.resource().equals(code.get(CODE_RESOURCE_URI)))
            throw unauthorized();

        String expectedChallenge = code.get(CODE_CHALLENGE);
        String actualChallenge = pkceChallenge(request.codeVerifier());
        if (!OAuthCodes.PKCE_S256.equals(code.get(CODE_CHALLENGE_METHOD))
            || !MessageDigest.isEqual(expectedChallenge.getBytes(StandardCharsets.US_ASCII),
                actualChallenge.getBytes(StandardCharsets.US_ASCII)))
            throw unauthorized();

        GrantContext grant = activeGrant(code.get(CODE_GRANT_ID), client.clientId(),
            request.resource());
        int consumed = dsl.update(AUTHORIZATION_CODE)
            .set(CODE_CONSUMED_AT, currentOffsetDateTime())
            .where(CODE_ID.eq(code.get(CODE_ID))
                .and(CODE_CONSUMED_AT.isNull())
                .and(CODE_EXPIRES_AT.gt(currentOffsetDateTime())))
            .execute();
        if (consumed != 1) throw unauthorized();

        List<String> scopes = readScopes(code.get(CODE_SCOPES));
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
                FW_AUTH_HUMAN_REFRESH_TOKEN.ID, REFRESH_FAMILY_ID, REFRESH_GRANT_ID, REFRESH_CLIENT_ID,
                REFRESH_HUMAN_NODE_ID, REFRESH_HUMAN_SESSION_ID, FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT,
                FW_AUTH_HUMAN_REFRESH_TOKEN.CONSUMED_AT, REFRESH_REVOKED_AT, FW_AUTH_HUMAN_REFRESH_TOKEN.REPLACED_BY_ID)
            .from(REFRESH_TOKEN)
            .where(FW_AUTH_HUMAN_REFRESH_TOKEN.TOKEN_HASH.eq(hash(request.refreshToken())))
            .forUpdate()
            .fetchOne();
        if (token == null) throw unauthorized();

        UUID grantId = token.get(REFRESH_GRANT_ID);
        UUID familyId = token.get(REFRESH_FAMILY_ID);
        if (token.get(FW_AUTH_HUMAN_REFRESH_TOKEN.CONSUMED_AT) != null
            || token.get(FW_AUTH_HUMAN_REFRESH_TOKEN.REPLACED_BY_ID) != null) {
            revokeGrantAndFamily(grantId, familyId);
            emitAuth("OAUTH", "REFRESH_REUSE", RuntimeEventRecorder.Outcome.REJECTED,
                "REFRESH_REUSE_DETECTED", null, HttpStatus.UNAUTHORIZED.value(),
                "OAuth refresh token reuse revoked grant family");
            throw unauthorized();
        }
        if (token.get(REFRESH_REVOKED_AT) != null
            || !token.get(FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT).isAfter(OffsetDateTime.now())
            || !client.clientId().equals(token.get(REFRESH_CLIENT_ID)))
            throw unauthorized();

        GrantContext grant = activeGrant(grantId, client.clientId(), request.resource());
        UUID replacementId = UUID.randomUUID();
        String replacementRefresh = randomToken(48);
        List<String> scopes = readScopes(grant.scopes());
        TokenResponse response = issueTokens(grant, scopes, new RefreshReplacement(
            replacementId, familyId, replacementRefresh));

        // Insert the replacement first because replaced_by_id is protected by an immediate FK.
        int consumed = dsl.update(REFRESH_TOKEN)
            .set(FW_AUTH_HUMAN_REFRESH_TOKEN.CONSUMED_AT, currentOffsetDateTime())
            .set(FW_AUTH_HUMAN_REFRESH_TOKEN.REPLACED_BY_ID, replacementId)
            .where(FW_AUTH_HUMAN_REFRESH_TOKEN.ID.eq(token.get(FW_AUTH_HUMAN_REFRESH_TOKEN.ID))
                .and(FW_AUTH_HUMAN_REFRESH_TOKEN.CONSUMED_AT.isNull())
                .and(REFRESH_REVOKED_AT.isNull()))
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

        dsl.insertInto(ACCESS_TOKEN)
            .columns(
                ACCESS_ID, ACCESS_TOKEN_HASH, ACCESS_GRANT_ID, ACCESS_CLIENT_ID,
                ACCESS_HUMAN_NODE_ID, ACCESS_HUMAN_SESSION_ID, ACCESS_RESOURCE_URI,
                ACCESS_SCOPES, ACCESS_EXPIRES_AT)
            .values(
                UUID.randomUUID(), hash(accessToken), grant.grantId(), grant.clientId(),
                grant.humanNodeId(), grant.humanSessionId(), grant.resourceUri(),
                JSONB.function valueOf() { [native code] }(json(scopes)),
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

        Table<?> g = GRANT.as("g");
        var gId = field(name("g", "id"), UUID.class);
        var gExpiresAt = field(name("g", "expires_at"), OffsetDateTime.class);
        var gStatus = field(name("g", "status"), String.class);
        int refreshInserted = dsl.insertInto(REFRESH_TOKEN)
            .columns(
                FW_AUTH_HUMAN_REFRESH_TOKEN.ID, FW_AUTH_HUMAN_REFRESH_TOKEN.TOKEN_HASH, REFRESH_FAMILY_ID, REFRESH_GRANT_ID,
                REFRESH_CLIENT_ID, REFRESH_HUMAN_NODE_ID, REFRESH_HUMAN_SESSION_ID, FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT)
            .select(select(
                    val(refreshId),
                    val(hash(refreshToken)),
                    val(familyId),
                    val(grant.grantId()),
                    val(grant.clientId()),
                    val(grant.humanNodeId()),
                    val(grant.humanSessionId()),
                    gExpiresAt)
                .from(g)
                .where(gId.eq(grant.grantId())
                    .and(gStatus.eq(OAuthGrantStatus.ACTIVE.code()))))
            .execute();
        if (refreshInserted != 1)
            throw new IllegalStateException("OAuth refresh token could not be persisted for the active grant");

        return new TokenResponse(accessToken, OAuthCodes.TOKEN_TYPE_BEARER, expiresIn, refreshToken,
            String.join(" ", scopes), grant.resourceUri());
    }

    private GrantContext activeGrant(UUID grantId, String clientId, String resourceUri) {
        Table<?> g = GRANT.as("g");
        Table<?> s = FW_AUTH_HUMAN_SESSION.as("s");
        var gId = field(name("g", "id"), UUID.class);
        var gClientId = field(name("g", "client_id"), String.class);
        var gHumanNodeId = field(name("g", "human_node_id"), UUID.class);
        var gHumanSessionId = field(name("g", "human_session_id"), UUID.class);
        var gResourceUri = field(name("g", "resource_uri"), String.class);
        var gScopes = field(name("g", "scopes"), JSONB.class);
        var gExpiresAt = field(name("g", "expires_at"), OffsetDateTime.class);
        var gStatus = field(name("g", "status"), String.class);
        var sId = field(name("s", "id"), UUID.class);
        var sIdentityNodeId = field(name("s", "human_identity_node_id"), UUID.class);
        var sStatus = field(name("s", "status"), String.class);
        var sExpiresAt = field(name("s", "expires_at"), OffsetDateTime.class);

        Record row = dsl.select(
                gId, gClientId, gHumanNodeId, gHumanSessionId, gResourceUri, gScopes, gExpiresAt)
            .from(g)
            .join(s).on(sId.eq(gHumanSessionId).and(sIdentityNodeId.eq(gHumanNodeId)))
            .where(gId.eq(grantId)
                .and(gClientId.eq(clientId))
                .and(gResourceUri.eq(resourceUri))
                .and(gStatus.eq(OAuthGrantStatus.ACTIVE.code()))
                .and(gExpiresAt.gt(currentOffsetDateTime()))
                .and(sStatus.eq(HumanSessionStatus.ACTIVE.code()))
                .and(sExpiresAt.gt(currentOffsetDateTime())))
            .fetchOne();
        if (row == null) throw unauthorized();
        OffsetDateTime expiresAt = row.get(gExpiresAt);
        long remainingSeconds = Duration.between(OffsetDateTime.now(), expiresAt).getSeconds();
        return new GrantContext(row.get(gId), row.get(gClientId),
            row.get(gHumanNodeId), row.get(gHumanSessionId),
            row.get(gResourceUri), row.get(gScopes),
            expiresAt, remainingSeconds);
    }

    /**
     * Hard-revokes every OAuth grant and credential bound to a HUMAN browser session.
     * Used when the HUMAN session family is torn down (logout, refresh reuse, explicit revoke).
     */
    @Transactional
    public int revokeGrantsBoundToHumanSession(UUID humanSessionId) {
        if (humanSessionId == null) return 0;
        int grants = dsl.update(GRANT)
            .set(GRANT_STATUS, OAuthGrantStatus.REVOKED.code())
            .set(GRANT_REVOKED_AT, currentOffsetDateTime())
            .where(GRANT_HUMAN_SESSION_ID.eq(humanSessionId)
                .and(GRANT_STATUS.eq(OAuthGrantStatus.ACTIVE.code())))
            .execute();
        dsl.update(ACCESS_TOKEN)
            .set(ACCESS_REVOKED_AT, currentOffsetDateTime())
            .where(ACCESS_HUMAN_SESSION_ID.eq(humanSessionId)
                .and(ACCESS_REVOKED_AT.isNull()))
            .execute();
        dsl.update(REFRESH_TOKEN)
            .set(REFRESH_REVOKED_AT, currentOffsetDateTime())
            .where(REFRESH_HUMAN_SESSION_ID.eq(humanSessionId)
                .and(REFRESH_REVOKED_AT.isNull()))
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
        dsl.update(GRANT)
            .set(GRANT_STATUS, OAuthGrantStatus.REVOKED.code())
            .set(GRANT_REVOKED_AT, currentOffsetDateTime())
            .where(GRANT_ID.eq(grantId)
                .and(GRANT_STATUS.eq(OAuthGrantStatus.ACTIVE.code())))
            .execute();
        dsl.update(ACCESS_TOKEN)
            .set(ACCESS_REVOKED_AT, currentOffsetDateTime())
            .where(ACCESS_GRANT_ID.eq(grantId)
                .and(ACCESS_REVOKED_AT.isNull()))
            .execute();
        dsl.update(REFRESH_TOKEN)
            .set(REFRESH_REVOKED_AT, currentOffsetDateTime())
            .where(REFRESH_FAMILY_ID.eq(familyId)
                .and(REFRESH_REVOKED_AT.isNull()))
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
