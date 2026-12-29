package io.framework.auth.internal.oauth;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticationEvents;
import io.framework.api.security.CorrelationContext;
import io.framework.auth.internal.jooq.Tables;
import io.framework.auth.internal.oauth.OAuthTokenIssuer.GrantContext;
import io.framework.auth.internal.oauth.OAuthTokenIssuer.IssuedTokens;
import io.framework.auth.internal.oauth.OAuthTokenIssuer.RefreshReplacement;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OAuthTokenService {

    private final DSLContext dsl;

    private final OAuthClientService clients;

    private final OAuthTokenCodec codec;

    private final OAuthAuthorizationCodeAuditRepository codeAudit;

    private final OAuthRefreshTokenAuditRepository refreshTokenAudit;

    private final OAuthGrantAuditRepository grantAudit;

    @Autowired
    public OAuthTokenService(
            DSLContext dsl,
            OAuthClientService clients,
            ObjectMapper mapper,
            OAuthAuthorizationCodeAuditRepository codeAudit,
            OAuthRefreshTokenAuditRepository refreshTokenAudit,
            OAuthGrantAuditRepository grantAudit,
            OAuthTokenIntrospectionService introspection,
            OAuthGrantLifecycleService lifecycle,
            OAuthTokenIssuer issuer,
            OAuthTokenEvents events) {
        this.dsl = dsl;
        this.clients = clients;
        this.codec = new OAuthTokenCodec(mapper);
        this.codeAudit = codeAudit;
        this.refreshTokenAudit = refreshTokenAudit;
        this.grantAudit = grantAudit;
        this.events = events;
        this.introspection = introspection;
        this.lifecycle = lifecycle;
        this.issuer = issuer;
    }

    @Transactional(readOnly = true)
    public TokenIntrospection introspect(String accessToken, String expectedResource) {
        return introspection.introspect(accessToken, expectedResource);
    }

    @Transactional
    public boolean isActiveDelegationSource(
            UUID accessTokenId,
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            String resourceUri) {
        return introspection.isActiveDelegationSource(
                accessTokenId, grantId, clientId, humanNodeId, humanSessionId, resourceUri);
    }

    TokenResponse exchangeAuthorizationCode(TokenRequest request, String authorizationHeader) {
        String requestedClientId = request == null ? null : safeAuditClientId(request.clientId());
        if (request == null || !OAuthCodes.GRANT_AUTHORIZATION_CODE.equals(request.grantType())) {
            throw exchangeFailure(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported grant_type",
                    requestedClientId,
                    null,
                    null,
                    "REJECTED",
                    "UNSUPPORTED_GRANT_TYPE");
        }
        ClientAuthentication authentication;
        try {
            authentication = authenticateClient(request.clientId(), authorizationHeader);
        } catch (ResponseStatusException failure) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid OAuth client authentication",
                    requestedClientId,
                    null,
                    null,
                    "REJECTED",
                    "CLIENT_AUTHENTICATION_FAILED");
        }
        OAuthClientDtos.ClientView client = authentication.client();
        String authenticatedClientId = safeAuditClientId(client.clientId());
        if (!client.grantTypes().contains(OAuthCodes.GRANT_AUTHORIZATION_CODE)) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "OAuth client cannot use authorization_code",
                    authenticatedClientId,
                    null,
                    null,
                    "REJECTED",
                    "CLIENT_GRANT_TYPE_NOT_ALLOWED");
        }
        requireExchangeParameters(request, authenticatedClientId);
        String codeHash = codec.hash(request.code());
        var codeReference = Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.as("code_reference");
        var grantReference = Tables.FW_AUTH_OAUTH_GRANT.as("grant_reference");
        Record codeIdentity =
                dsl.select(
                                codeReference.ID,
                                codeReference.GRANT_ID,
                                grantReference.HUMAN_SESSION_ID)
                        .from(codeReference)
                        .join(grantReference)
                        .on(grantReference.ID.eq(codeReference.GRANT_ID))
                        .where(codeReference.CODE_HASH.eq(codeHash))
                        .fetchOne();
        if (codeIdentity == null) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid authorization code",
                    authenticatedClientId,
                    null,
                    null,
                    "REJECTED",
                    "CODE_NOT_FOUND");
        }
        UUID codeId = codeIdentity.get(codeReference.ID);
        UUID grantId = codeIdentity.get(codeReference.GRANT_ID);
        UUID humanSessionId = codeIdentity.get(grantReference.HUMAN_SESSION_ID);
        if (humanSessionId == null) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "HUMAN session is no longer active",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REJECTED",
                    "GRANT_OR_SESSION_INACTIVE");
        }
        Record lockedSession =
                dsl.select(FW_AUTH_HUMAN_SESSION.ID)
                        .from(FW_AUTH_HUMAN_SESSION)
                        .where(FW_AUTH_HUMAN_SESSION.ID.eq(humanSessionId))
                        .forUpdate()
                        .fetchOne();
        if (lockedSession == null) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "HUMAN session is no longer active",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REJECTED",
                    "GRANT_OR_SESSION_INACTIVE");
        }
        Record code =
                dsl.select(
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.ID,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.GRANT_ID,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.REDIRECT_URI,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_CHALLENGE,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_CHALLENGE_METHOD,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.RESOURCE_URI,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.SCOPES,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.EXPIRES_AT,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CONSUMED_AT)
                        .from(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE)
                        .where(
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE
                                        .ID
                                        .eq(codeId)
                                        .and(
                                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_HASH
                                                        .eq(codeHash)))
                        .forUpdate()
                        .fetchOne();
        if (code == null) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid authorization code",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REJECTED",
                    "CODE_NOT_FOUND");
        }
        if (code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CONSUMED_AT) != null) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "Authorization code has already been consumed",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REPLAYED",
                    "CODE_REPLAYED");
        }
        if (!code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.EXPIRES_AT)
                .isAfter(OffsetDateTime.now())) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "Authorization code has expired",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REJECTED",
                    "CODE_EXPIRED");
        }
        if (!client.clientId()
                .equals(code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CLIENT_ID))) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "Authorization code belongs to another client",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REJECTED",
                    "CLIENT_MISMATCH");
        }
        if (!request.redirectUri()
                .equals(code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.REDIRECT_URI))) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "Authorization code redirect URI mismatch",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REJECTED",
                    "REDIRECT_URI_MISMATCH");
        }
        if (!request.resource()
                .equals(code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.RESOURCE_URI))) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "Authorization code resource mismatch",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REJECTED",
                    "RESOURCE_MISMATCH");
        }
        String expectedChallenge = code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_CHALLENGE);
        String actualChallenge = codec.pkceChallenge(request.codeVerifier());
        if (!OAuthCodes.PKCE_S256.equals(
                        code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_CHALLENGE_METHOD))
                || !MessageDigest.isEqual(
                        expectedChallenge.getBytes(StandardCharsets.US_ASCII),
                        actualChallenge.getBytes(StandardCharsets.US_ASCII))) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "Authorization code PKCE verification failed",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REJECTED",
                    "PKCE_VERIFICATION_FAILED");
        }
        GrantContext grant;
        try {
            grant = issuer.activeGrant(grantId, client.clientId(), request.resource());
        } catch (ResponseStatusException failure) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "OAuth grant or HUMAN session is no longer active",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REJECTED",
                    "GRANT_OR_SESSION_INACTIVE");
        }
        if (grant.remainingSeconds() < 1) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "OAuth grant has expired",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REJECTED",
                    "GRANT_EXPIRED");
        }
        List<String> scopes =
                codec.readScopes(code.get(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.SCOPES));
        int consumed =
                dsl.update(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE)
                        .set(
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CONSUMED_AT,
                                currentOffsetDateTime())
                        .where(
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE
                                        .ID
                                        .eq(codeId)
                                        .and(
                                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CONSUMED_AT
                                                        .isNull())
                                        .and(
                                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.EXPIRES_AT
                                                        .gt(currentOffsetDateTime())))
                        .execute();
        if (consumed != 1) {
            throw exchangeFailure(
                    HttpStatus.UNAUTHORIZED,
                    "Authorization code could not be consumed",
                    authenticatedClientId,
                    codeId,
                    grantId,
                    "REJECTED",
                    "CODE_CONSUMPTION_CONFLICT");
        }
        IssuedTokens issued = issuer.issueTokens(grant, scopes, null);
        refreshTokenAudit.appendIssued(
                issued.refreshTokenId(),
                grant.grantId(),
                grant.clientId(),
                grant.humanNodeId(),
                grant.humanSessionId(),
                CorrelationContext.current());
        codeAudit.append(
                new OAuthAuthorizationCodeAuditRepository.Event(
                        codeId,
                        grantId,
                        authenticatedClientId,
                        "SUCCEEDED",
                        "CODE_EXCHANGED",
                        CorrelationContext.current()));
        return issued.response();
    }

    private OAuthAuthorizationCodeExchangeException exchangeFailure(
            HttpStatus status,
            String message,
            String clientId,
            UUID codeId,
            UUID grantId,
            String outcome,
            String reasonCode) {
        return new OAuthAuthorizationCodeExchangeException(
                status, message, clientId, codeId, grantId, outcome, reasonCode);
    }

    private String safeAuditClientId(String clientId) {
        return clientId == null || clientId.isBlank() || clientId.length() > 96 ? null : clientId;
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public TokenResponse refresh(TokenRequest request, String authorizationHeader) {
        requireGrantType(request, OAuthCodes.GRANT_REFRESH_TOKEN);
        ClientAuthentication authentication =
                authenticateClient(request.clientId(), authorizationHeader);
        OAuthClientDtos.ClientView client = authentication.client();
        if (!client.grantTypes().contains(OAuthCodes.GRANT_REFRESH_TOKEN)) throw unauthorized();
        if (request.refreshToken() == null
                || request.refreshToken().isBlank()
                || request.resource() == null)
            throw badRequest("refresh_token and resource are required");
        String presentedTokenHash = codec.hash(request.refreshToken());
        Record tokenReference =
                dsl.select(
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_SESSION_ID)
                        .from(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
                        .where(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.TOKEN_HASH.eq(presentedTokenHash))
                        .fetchOne();
        if (tokenReference == null) throw unauthorized();
        UUID humanSessionId =
                tokenReference.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_SESSION_ID);
        if (humanSessionId == null) throw unauthorized();
        // Session teardown locks the HUMAN session before grants and token families.
        // Refresh must use the same lock order to serialize with logout/security revocation.
        Record lockedSession =
                dsl.select(FW_AUTH_HUMAN_SESSION.ID)
                        .from(FW_AUTH_HUMAN_SESSION)
                        .where(FW_AUTH_HUMAN_SESSION.ID.eq(humanSessionId))
                        .forUpdate()
                        .fetchOne();
        if (lockedSession == null) throw unauthorized();
        Record token =
                dsl.select(
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.FAMILY_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.GRANT_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_NODE_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_SESSION_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.EXPIRES_AT,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REPLACED_BY_ID)
                        .from(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
                        .where(
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN
                                        .ID
                                        .eq(
                                                tokenReference.get(
                                                        Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID))
                                        .and(
                                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.TOKEN_HASH.eq(
                                                        presentedTokenHash)))
                        .forUpdate()
                        .fetchOne();
        if (token == null) throw unauthorized();
        UUID grantId = token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.GRANT_ID);
        UUID familyId = token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.FAMILY_ID);
        if (token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT) != null
                || token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REPLACED_BY_ID) != null) {
            lifecycle.revokeGrantAndFamily(
                    grantId,
                    familyId,
                    OAuthGrantAuditRepository.RefreshRevocationReason.REFRESH_REUSE_DETECTED);
            events.emitAuth(
                    "OAUTH",
                    "REFRESH_REUSE",
                    AuthenticationEvents.Outcome.REJECTED,
                    "REFRESH_REUSE_DETECTED",
                    null,
                    HttpStatus.UNAUTHORIZED.value(),
                    "OAuth refresh token reuse revoked grant family");
            throw unauthorized();
        }
        if (token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT) != null
                || !token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.EXPIRES_AT)
                        .isAfter(OffsetDateTime.now())
                || !client.clientId()
                        .equals(token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CLIENT_ID)))
            throw unauthorized();
        GrantContext grant = issuer.activeGrant(grantId, client.clientId(), request.resource());
        UUID replacementId = UUID.randomUUID();
        String replacementRefresh = codec.randomToken(48);
        List<String> scopes = codec.readScopes(grant.scopes());
        IssuedTokens issued =
                issuer.issueTokens(
                        grant,
                        scopes,
                        new RefreshReplacement(replacementId, familyId, replacementRefresh));
        // Insert the replacement first because replaced_by_id is protected by an immediate FK.
        int consumed =
                dsl.update(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
                        .set(
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT,
                                currentOffsetDateTime())
                        .set(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REPLACED_BY_ID, replacementId)
                        .where(
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN
                                        .ID
                                        .eq(token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID))
                                        .and(
                                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT
                                                        .isNull())
                                        .and(
                                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT
                                                        .isNull()))
                        .execute();
        if (consumed != 1) {
            lifecycle.revokeGrantAndFamily(
                    grantId,
                    familyId,
                    OAuthGrantAuditRepository.RefreshRevocationReason.REFRESH_ROTATION_CONFLICT);
            throw unauthorized();
        }
        refreshTokenAudit.appendRotated(
                issued.refreshTokenId(),
                token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID),
                grant.grantId(),
                grant.clientId(),
                grant.humanNodeId(),
                grant.humanSessionId(),
                CorrelationContext.current());
        return issued.response();
    }

    /**
     * RFC 7009 revocation. A client revokes the authorization grant that issued the presented
     * token, which invalidates every access and refresh token in it.
     */
    @Transactional
    public void revoke(TokenRevocationRequest request, String authorizationHeader) {
        if (request == null) throw badRequest("token is required");
        ClientAuthentication authentication =
                authenticateClient(request.clientId(), authorizationHeader);
        String tokenValue = request.token();
        if (tokenValue == null || tokenValue.isBlank() || tokenValue.length() > 4096)
            throw badRequest("token is required and must not exceed 4096 characters");
        String tokenHash = codec.hash(tokenValue);
        RevocationTarget target = findRevocationTarget(tokenHash, request.tokenTypeHint());
        if (target == null || !authentication.client().clientId().equals(target.clientId())) return;
        // Keep the same first lock as refresh and HUMAN session teardown.
        Record lockedSession =
                dsl.select(FW_AUTH_HUMAN_SESSION.ID)
                        .from(FW_AUTH_HUMAN_SESSION)
                        .where(FW_AUTH_HUMAN_SESSION.ID.eq(target.humanSessionId()))
                        .forUpdate()
                        .fetchOne();
        if (lockedSession == null
                || !lockActiveRevocationTarget(
                        target, tokenHash, authentication.client().clientId())) return;
        Record grant =
                dsl.select(
                                Tables.FW_AUTH_OAUTH_GRANT.ID,
                                Tables.FW_AUTH_OAUTH_GRANT.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_NODE_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.STATUS)
                        .from(Tables.FW_AUTH_OAUTH_GRANT)
                        .where(
                                Tables.FW_AUTH_OAUTH_GRANT
                                        .ID
                                        .eq(target.grantId())
                                        .and(
                                                Tables.FW_AUTH_OAUTH_GRANT.CLIENT_ID.eq(
                                                        authentication.client().clientId())))
                        .forUpdate()
                        .fetchOne();
        if (grant == null
                || !OAuthGrantStatus.ACTIVE.matches(grant.get(Tables.FW_AUTH_OAUTH_GRANT.STATUS))
                || !target.humanNodeId().equals(grant.get(Tables.FW_AUTH_OAUTH_GRANT.HUMAN_NODE_ID))
                || !target.humanSessionId()
                        .equals(grant.get(Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID))) return;
        int changed =
                dsl.update(Tables.FW_AUTH_OAUTH_GRANT)
                        .set(Tables.FW_AUTH_OAUTH_GRANT.STATUS, OAuthGrantStatus.REVOKED.code())
                        .set(Tables.FW_AUTH_OAUTH_GRANT.REVOKED_AT, currentOffsetDateTime())
                        .where(
                                Tables.FW_AUTH_OAUTH_GRANT
                                        .ID
                                        .eq(target.grantId())
                                        .and(
                                                Tables.FW_AUTH_OAUTH_GRANT.STATUS.eq(
                                                        OAuthGrantStatus.ACTIVE.code())))
                        .execute();
        if (changed != 1) return;
        dsl.update(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN)
                .set(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN
                                .GRANT_ID
                                .eq(target.grantId())
                                .and(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT.isNull()))
                .execute();
        dsl.update(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
                .set(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_AUTH_OAUTH_REFRESH_TOKEN
                                .GRANT_ID
                                .eq(target.grantId())
                                .and(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT.isNull()))
                .execute();
        grantAudit.appendClientRevoked(
                grant.get(Tables.FW_AUTH_OAUTH_GRANT.ID),
                grant.get(Tables.FW_AUTH_OAUTH_GRANT.CLIENT_ID),
                grant.get(Tables.FW_AUTH_OAUTH_GRANT.HUMAN_NODE_ID),
                grant.get(Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID),
                target.accessTokenId(),
                target.refreshTokenId(),
                CorrelationContext.current());
    }

    private boolean lockActiveRevocationTarget(
            RevocationTarget target, String tokenHash, String authenticatedClientId) {
        OffsetDateTime now = OffsetDateTime.now();
        if (target.accessTokenId() != null) {
            Record token =
                    dsl.select(
                                    Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.GRANT_ID,
                                    Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.CLIENT_ID,
                                    Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_NODE_ID,
                                    Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_SESSION_ID,
                                    Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.EXPIRES_AT,
                                    Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT)
                            .from(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN)
                            .where(
                                    Tables.FW_AUTH_OAUTH_ACCESS_TOKEN
                                            .ID
                                            .eq(target.accessTokenId())
                                            .and(
                                                    Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.TOKEN_HASH.eq(
                                                            tokenHash))
                                            .and(
                                                    Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.CLIENT_ID.eq(
                                                            authenticatedClientId)))
                            .forUpdate()
                            .fetchOne();
            return token != null
                    && token.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT) == null
                    && token.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.EXPIRES_AT).isAfter(now)
                    && target.grantId()
                            .equals(token.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.GRANT_ID))
                    && target.humanNodeId()
                            .equals(token.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_NODE_ID))
                    && target.humanSessionId()
                            .equals(token.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_SESSION_ID));
        }
        if (target.refreshTokenId() != null) {
            Record token =
                    dsl.select(
                                    Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.GRANT_ID,
                                    Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CLIENT_ID,
                                    Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_NODE_ID,
                                    Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_SESSION_ID,
                                    Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.EXPIRES_AT,
                                    Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT,
                                    Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT,
                                    Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REPLACED_BY_ID)
                            .from(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
                            .where(
                                    Tables.FW_AUTH_OAUTH_REFRESH_TOKEN
                                            .ID
                                            .eq(target.refreshTokenId())
                                            .and(
                                                    Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.TOKEN_HASH
                                                            .eq(tokenHash))
                                            .and(
                                                    Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CLIENT_ID.eq(
                                                            authenticatedClientId)))
                            .forUpdate()
                            .fetchOne();
            return token != null
                    && token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT) == null
                    && token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT) == null
                    && token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REPLACED_BY_ID) == null
                    && token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.EXPIRES_AT).isAfter(now)
                    && target.grantId()
                            .equals(token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.GRANT_ID))
                    && target.humanNodeId()
                            .equals(token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_NODE_ID))
                    && target.humanSessionId()
                            .equals(token.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_SESSION_ID));
        }
        return false;
    }

    private RevocationTarget findRevocationTarget(String tokenHash, String tokenTypeHint) {
        OffsetDateTime now = OffsetDateTime.now();
        if (OAuthCodes.GRANT_REFRESH_TOKEN.equals(tokenTypeHint)) {
            RevocationTarget refresh = findRefreshRevocationTarget(tokenHash, now);
            return refresh != null ? refresh : findAccessRevocationTarget(tokenHash, now);
        }
        RevocationTarget access = findAccessRevocationTarget(tokenHash, now);
        return access != null ? access : findRefreshRevocationTarget(tokenHash, now);
    }

    private RevocationTarget findAccessRevocationTarget(String tokenHash, OffsetDateTime now) {
        Record row =
                dsl.select(
                                Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.ID,
                                Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.GRANT_ID,
                                Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_NODE_ID,
                                Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_SESSION_ID,
                                Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.EXPIRES_AT,
                                Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT)
                        .from(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN)
                        .where(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.TOKEN_HASH.eq(tokenHash))
                        .fetchOne();
        if (row == null
                || row.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT) != null
                || !row.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.EXPIRES_AT).isAfter(now)) return null;
        return new RevocationTarget(
                row.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.ID),
                row.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.GRANT_ID),
                row.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.CLIENT_ID),
                row.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_NODE_ID),
                row.get(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_SESSION_ID),
                null);
    }

    private RevocationTarget findRefreshRevocationTarget(String tokenHash, OffsetDateTime now) {
        Record row =
                dsl.select(
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.GRANT_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_NODE_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_SESSION_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.EXPIRES_AT,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REPLACED_BY_ID)
                        .from(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
                        .where(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.TOKEN_HASH.eq(tokenHash))
                        .fetchOne();
        if (row == null
                || row.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CONSUMED_AT) != null
                || row.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT) != null
                || row.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REPLACED_BY_ID) != null
                || !row.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.EXPIRES_AT).isAfter(now))
            return null;
        return new RevocationTarget(
                null,
                row.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.GRANT_ID),
                row.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CLIENT_ID),
                row.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_NODE_ID),
                row.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_SESSION_ID),
                row.get(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID));
    }

    /**
     * ACTIVE grants past {@code expires_at} → EXPIRED + audit (ADR-0169). {@code revoked_at} stays
     * null.
     */
    @Transactional
    public int expireDueGrants() {
        return lifecycle.expireDueGrants();
    }

    /**
     * ACTIVE grants bound to a HUMAN session → EXPIRED (session natural-expiry cascade, ADR-0169).
     */
    @Transactional
    public int expireGrantsBoundToHumanSession(UUID humanSessionId) {
        return lifecycle.expireGrantsBoundToHumanSession(humanSessionId);
    }

    /**
     * Hard-revokes every OAuth grant and credential bound to a HUMAN browser session. Used when the
     * HUMAN session family is torn down (logout, refresh reuse, explicit revoke).
     */
    @Transactional
    public int revokeGrantsBoundToHumanSession(UUID humanSessionId) {
        return lifecycle.revokeGrantsBoundToHumanSession(humanSessionId);
    }

    private ClientAuthentication authenticateClient(
            String bodyClientId, String authorizationHeader) {
        if (authorizationHeader != null && !authorizationHeader.isBlank()) {
            if (!authorizationHeader.startsWith("Basic ")) throw unauthorized();
            try {
                String decoded =
                        new String(
                                Base64.getDecoder().decode(authorizationHeader.substring(6).trim()),
                                StandardCharsets.UTF_8);
                int separator = decoded.indexOf(':');
                if (separator <= 0) throw unauthorized();
                String clientId =
                        URLDecoder.decode(decoded.substring(0, separator), StandardCharsets.UTF_8);
                String secret =
                        URLDecoder.decode(decoded.substring(separator + 1), StandardCharsets.UTF_8);
                if (bodyClientId != null && !bodyClientId.equals(clientId)) throw unauthorized();
                return new ClientAuthentication(
                        clients.authenticateTokenEndpointClient(clientId, secret));
            } catch (IllegalArgumentException exception) {
                throw unauthorized();
            }
        }
        if (bodyClientId == null || bodyClientId.isBlank()) throw unauthorized();
        return new ClientAuthentication(
                clients.authenticateTokenEndpointClient(bodyClientId, null));
    }

    private void requireGrantType(TokenRequest request, String expected) {
        if (request == null || !expected.equals(request.grantType()))
            throw badRequest("Unsupported grant_type");
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "OAuth token request is invalid");
    }

    public record TokenIntrospection(
            boolean active,
            String accessTokenId,
            String grantId,
            String clientId,
            String subject,
            String sessionId,
            String resource,
            String scope,
            long expiresAt) {

        static TokenIntrospection inactive() {
            return new TokenIntrospection(false, null, null, null, null, null, null, null, 0);
        }
    }

    public record TokenRequest(
            String grantType,
            String clientId,
            String code,
            String redirectUri,
            String codeVerifier,
            String refreshToken,
            String resource) {}

    public record TokenRevocationRequest(String clientId, String token, String tokenTypeHint) {}

    public record TokenResponse(
            String accessToken,
            String tokenType,
            long expiresIn,
            String refreshToken,
            String scope,
            String resource) {}

    private record ClientAuthentication(OAuthClientDtos.ClientView client) {}

    private record RevocationTarget(
            UUID accessTokenId,
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            UUID refreshTokenId) {}

    private final OAuthTokenEvents events;

    private final OAuthTokenIntrospectionService introspection;

    private final OAuthGrantLifecycleService lifecycle;

    private final OAuthTokenIssuer issuer;

    private void requireExchangeParameters(TokenRequest request, String authenticatedClientId) {
        if (request.code() == null
                || request.code().isBlank()
                || request.redirectUri() == null
                || request.resource() == null
                || !codec.validVerifier(request.codeVerifier())) {
            throw exchangeFailure(
                    HttpStatus.BAD_REQUEST,
                    "Authorization code, redirect_uri, resource, and PKCE verifier are required",
                    authenticatedClientId,
                    null,
                    null,
                    "REJECTED",
                    "INVALID_EXCHANGE_REQUEST");
        }
    }
}
