package io.framework.auth.internal.oauth;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_CREDENTIAL;
import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static io.framework.auth.internal.persistence.IdentityStateTable.FW_NODE;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.least;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.val;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeStatus;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.security.AuthenticationEvents;
import io.framework.api.security.CorrelationContext;
import io.framework.auth.internal.human.HumanCredentialStatus;
import io.framework.auth.internal.human.HumanSessionStatus;
import io.framework.auth.internal.jooq.Tables;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@Service
public class OAuthAuthorizationService {

    private static final long PENDING_TTL_SECONDS = 300;

    private static final long AUTHORIZATION_CODE_TTL_SECONDS = 60;

    private static final long GRANT_TTL_DAYS = 30;

    private final DSLContext dsl;

    private final OAuthClientService clients;

    private final ObjectMapper mapper;

    private final OAuthGrantAuditRepository grantAudit;

    private final SecureRandom random = new SecureRandom();

    @Autowired(required = false)
    private AuthenticationEvents runtimeEvents;

    public OAuthAuthorizationService(
            DSLContext dsl,
            OAuthClientService clients,
            ObjectMapper mapper,
            OAuthGrantAuditRepository grantAudit) {
        this.dsl = dsl;
        this.clients = clients;
        this.mapper = mapper;
        this.grantAudit = grantAudit;
    }

    @Transactional
    public PendingAuthorization begin(
            AuthenticatedContext human,
            String clientId,
            String redirectUri,
            String resourceUri,
            List<String> requestedScopes,
            String codeChallenge,
            String codeChallengeMethod,
            String state) {
        UUID humanNodeId = requireHuman(human);
        UUID sessionId = sessionId(human);
        OAuthClientDtos.ClientView client = clients.findActiveByClientId(clientId);
        if (!client.grantTypes().contains(OAuthCodes.GRANT_AUTHORIZATION_CODE)
                || !client.responseTypes().contains(OAuthCodes.RESPONSE_CODE))
            throw badRequest("OAuth client does not support authorization_code");
        if (redirectUri == null || !client.redirectUris().contains(redirectUri))
            throw badRequest("redirect_uri does not exactly match a registered URI");
        if (resourceUri == null || !client.allowedResources().contains(resourceUri))
            throw badRequest("resource is not registered for this OAuth client");
        if (!OAuthCodes.PKCE_S256.equals(codeChallengeMethod)
                || codeChallenge == null
                || !codeChallenge.matches("[A-Za-z0-9_-]{43}"))
            throw badRequest("PKCE S256 code_challenge is required");
        if (state == null || state.isBlank() || state.length() > 512)
            throw badRequest("state is required and must not exceed 512 characters");
        List<String> scopes = requestedScopes == null ? List.of() : List.copyOf(requestedScopes);
        requireAllowedScopes(scopes, client);
        lockActiveHumanSession(humanNodeId, sessionId);
        String csrfToken = randomToken(32);
        UUID requestId = UUID.randomUUID();
        dsl.insertInto(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION)
                .columns(
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.ID,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.CLIENT_ID,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.HUMAN_NODE_ID,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.HUMAN_SESSION_ID,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.REDIRECT_URI,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.RESOURCE_URI,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.SCOPES,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.CODE_CHALLENGE,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.CODE_CHALLENGE_METHOD,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATE_VALUE,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.CSRF_TOKEN_HASH,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATUS,
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.EXPIRES_AT)
                .values(
                        requestId,
                        clientId,
                        humanNodeId,
                        sessionId,
                        redirectUri,
                        resourceUri,
                        JSONB.valueOf(json(scopes)),
                        codeChallenge,
                        OAuthCodes.PKCE_S256,
                        state,
                        hash(csrfToken),
                        OAuthPendingStatus.PENDING.code(),
                        OffsetDateTime.now().plusSeconds(PENDING_TTL_SECONDS))
                .execute();
        return new PendingAuthorization(
                requestId,
                client.clientName(),
                resourceUri,
                scopes,
                redirectUri,
                csrfToken,
                PENDING_TTL_SECONDS);
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public String decide(
            AuthenticatedContext human, UUID requestId, String csrfToken, boolean approved) {
        UUID humanNodeId = requireHuman(human);
        UUID sessionId = sessionId(human);
        lockActiveHumanSession(humanNodeId, sessionId);
        Record pending =
                dsl.select(
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.ID,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.HUMAN_NODE_ID,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.HUMAN_SESSION_ID,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.REDIRECT_URI,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.RESOURCE_URI,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.SCOPES,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.CODE_CHALLENGE,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.CODE_CHALLENGE_METHOD,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATE_VALUE,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.CSRF_TOKEN_HASH,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATUS,
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.EXPIRES_AT)
                        .from(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION)
                        .where(
                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION
                                        .ID
                                        .eq(requestId)
                                        .and(
                                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION
                                                        .HUMAN_NODE_ID.eq(humanNodeId))
                                        .and(
                                                Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION
                                                        .HUMAN_SESSION_ID.eq(sessionId)))
                        .forUpdate()
                        .fetchOne();
        if (pending == null)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "OAuth authorization request is no longer pending");
        String pendingStatus = pending.get(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATUS);
        if (!OAuthPendingStatus.PENDING.matches(pendingStatus)) {
            // Duplicate Approve/Deny (browser double-submit or Back+resubmit): send the client
            // home without issuing another code so the UI can recover instead of Whitelabel 409.
            return redirect(
                    pending.get(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.REDIRECT_URI),
                    "error",
                    "already_processed",
                    pending.get(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATE_VALUE));
        }
        if (!pending.get(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.EXPIRES_AT)
                .isAfter(OffsetDateTime.now())) {
            dsl.update(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION)
                    .set(
                            Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATUS,
                            OAuthPendingStatus.EXPIRED.code())
                    .set(
                            Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.DECIDED_AT,
                            currentOffsetDateTime())
                    .where(
                            Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION
                                    .ID
                                    .eq(requestId)
                                    .and(
                                            Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATUS.eq(
                                                    OAuthPendingStatus.PENDING.code())))
                    .execute();
            throw new ResponseStatusException(
                    HttpStatus.GONE, "OAuth authorization request has expired");
        }
        if (csrfToken == null
                || csrfToken.isBlank()
                || !MessageDigest.isEqual(
                        pending.get(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.CSRF_TOKEN_HASH)
                                .getBytes(StandardCharsets.US_ASCII),
                        hash(csrfToken).getBytes(StandardCharsets.US_ASCII)))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "OAuth authorization CSRF validation failed");
        String redirectUri = pending.get(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.REDIRECT_URI);
        String state = pending.get(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATE_VALUE);
        if (!approved) {
            dsl.update(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION)
                    .set(
                            Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATUS,
                            OAuthPendingStatus.DENIED.code())
                    .set(
                            Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.DECIDED_AT,
                            currentOffsetDateTime())
                    .where(
                            Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION
                                    .ID
                                    .eq(requestId)
                                    .and(
                                            Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATUS.eq(
                                                    OAuthPendingStatus.PENDING.code())))
                    .execute();
            emitAuth(
                    "OAUTH_CONSENT",
                    AuthenticationEvents.Outcome.REJECTED,
                    "CONSENT_DENIED",
                    humanNodeId,
                    null,
                    "OAuth consent denied");
            return redirect(redirectUri, "error", "access_denied", state);
        }
        UUID grantId = UUID.randomUUID();
        // Grant client_id is the public OAuth client identifier, not the grant's UUID.
        String oauthClientId = pending.get(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.CLIENT_ID);
        String resourceUri = pending.get(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.RESOURCE_URI);
        JSONB scopes = pending.get(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.SCOPES);
        var s = FW_AUTH_HUMAN_SESSION.as("s");
        int grantInserted =
                dsl.insertInto(Tables.FW_AUTH_OAUTH_GRANT)
                        .columns(
                                Tables.FW_AUTH_OAUTH_GRANT.ID,
                                Tables.FW_AUTH_OAUTH_GRANT.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_NODE_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.RESOURCE_URI,
                                Tables.FW_AUTH_OAUTH_GRANT.SCOPES,
                                Tables.FW_AUTH_OAUTH_GRANT.STATUS,
                                Tables.FW_AUTH_OAUTH_GRANT.EXPIRES_AT)
                        .select(
                                select(
                                                val(grantId),
                                                val(oauthClientId),
                                                val(humanNodeId),
                                                val(sessionId),
                                                val(resourceUri),
                                                val(scopes),
                                                val(OAuthGrantStatus.ACTIVE.code()),
                                                least(
                                                        s.EXPIRES_AT,
                                                        val(
                                                                OffsetDateTime.now()
                                                                        .plusDays(GRANT_TTL_DAYS))))
                                        .from(s)
                                        .where(
                                                s.ID.eq(sessionId)
                                                        .and(
                                                                s.HUMAN_IDENTITY_NODE_ID.eq(
                                                                        humanNodeId))
                                                        .and(
                                                                s.STATUS.eq(
                                                                        HumanSessionStatus.ACTIVE
                                                                                .code()))
                                                        .and(
                                                                s.EXPIRES_AT.gt(
                                                                        currentOffsetDateTime()))))
                        .execute();
        if (grantInserted != 1)
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "HUMAN session is no longer active");
        grantAudit.appendCreated(
                grantId, oauthClientId, humanNodeId, sessionId, CorrelationContext.current());
        String code = randomToken(32);
        int codeInserted =
                dsl.insertInto(Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE)
                        .columns(
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.ID,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_HASH,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.GRANT_ID,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.REDIRECT_URI,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_CHALLENGE,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.CODE_CHALLENGE_METHOD,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.RESOURCE_URI,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.SCOPES,
                                Tables.FW_AUTH_OAUTH_AUTHORIZATION_CODE.EXPIRES_AT)
                        .values(
                                UUID.randomUUID(),
                                hash(code),
                                grantId,
                                oauthClientId,
                                redirectUri,
                                pending.get(
                                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.CODE_CHALLENGE),
                                OAuthCodes.PKCE_S256,
                                resourceUri,
                                scopes,
                                OffsetDateTime.now().plusSeconds(AUTHORIZATION_CODE_TTL_SECONDS))
                        .execute();
        if (codeInserted != 1)
            throw new IllegalStateException("OAuth authorization code was not persisted");
        dsl.update(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION)
                .set(
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATUS,
                        OAuthPendingStatus.APPROVED.code())
                .set(Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.DECIDED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION
                                .ID
                                .eq(requestId)
                                .and(
                                        Tables.FW_AUTH_OAUTH_PENDING_AUTHORIZATION.STATUS.eq(
                                                OAuthPendingStatus.PENDING.code())))
                .execute();
        emitAuth(
                "OAUTH_CONSENT",
                AuthenticationEvents.Outcome.SUCCEEDED,
                "CONSENT_APPROVED",
                humanNodeId,
                null,
                "OAuth consent approved");
        return redirect(redirectUri, "code", code, state);
    }

    private void emitAuth(
            String operation,
            AuthenticationEvents.Outcome outcome,
            String reasonCode,
            UUID humanNodeId,
            Integer httpStatus,
            String diagnostic) {
        if (runtimeEvents == null) return;
        runtimeEvents.recordAuthEvent(
                CorrelationContext.current(),
                "OAUTH",
                operation,
                outcome,
                reasonCode,
                humanNodeId,
                null,
                httpStatus);
    }

    private String redirect(String redirectUri, String key, String value, String state) {
        return UriComponentsBuilder.fromUriString(redirectUri)
                .queryParam(key, value)
                .queryParam("state", state)
                .build()
                .encode()
                .toUriString();
    }

    private void lockActiveHumanSession(UUID humanNodeId, UUID sessionId) {
        Record session =
                dsl.select(
                                FW_AUTH_HUMAN_SESSION.HUMAN_CREDENTIAL_ID,
                                FW_AUTH_HUMAN_SESSION.CREDENTIAL_REVISION,
                                FW_AUTH_HUMAN_SESSION.IDENTITY_REVISION)
                        .from(FW_AUTH_HUMAN_SESSION)
                        .where(
                                FW_AUTH_HUMAN_SESSION
                                        .ID
                                        .eq(sessionId)
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.HUMAN_IDENTITY_NODE_ID.eq(
                                                        humanNodeId))
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.STATUS.eq(
                                                        HumanSessionStatus.ACTIVE.code()))
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.EXPIRES_AT.gt(
                                                        currentOffsetDateTime())))
                        .forUpdate()
                        .fetchOne();
        if (session == null)
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "HUMAN browser session is no longer active");
        boolean credentialActive =
                dsl.fetchExists(
                        dsl.selectOne()
                                .from(FW_AUTH_HUMAN_CREDENTIAL)
                                .where(
                                        FW_AUTH_HUMAN_CREDENTIAL
                                                .ID
                                                .eq(
                                                        session.get(
                                                                FW_AUTH_HUMAN_SESSION
                                                                        .HUMAN_CREDENTIAL_ID))
                                                .and(
                                                        FW_AUTH_HUMAN_CREDENTIAL
                                                                .HUMAN_IDENTITY_NODE_ID.eq(
                                                                humanNodeId))
                                                .and(
                                                        FW_AUTH_HUMAN_CREDENTIAL.STATUS.eq(
                                                                HumanCredentialStatus.ACTIVE
                                                                        .code()))
                                                .and(
                                                        FW_AUTH_HUMAN_CREDENTIAL.REVISION.eq(
                                                                session.get(
                                                                        FW_AUTH_HUMAN_SESSION
                                                                                .CREDENTIAL_REVISION)))));
        boolean identityActive =
                dsl.fetchExists(
                        dsl.selectOne()
                                .from(FW_NODE)
                                .where(
                                        FW_NODE.id
                                                .eq(humanNodeId)
                                                .and(FW_NODE.status.eq(NodeStatus.ACTIVE.code()))
                                                .and(
                                                        FW_NODE.revision.eq(
                                                                session.get(
                                                                        FW_AUTH_HUMAN_SESSION
                                                                                .IDENTITY_REVISION)))));
        if (!credentialActive || !identityActive)
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "HUMAN identity or credential is no longer active");
    }

    private UUID requireHuman(AuthenticatedContext context) {
        if (context == null || context.humanNodeId() == null)
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "HUMAN browser session is required");
        return context.humanNodeId();
    }

    private UUID sessionId(AuthenticatedContext context) {
        try {
            Object value = context.attributes().get("sessionId");
            return UUID.fromString(value == null ? "" : value.toString());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "HUMAN browser session is invalid");
        }
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot serialize OAuth scopes", exception);
        }
    }

    private String randomToken(int bytes) {
        byte[] value = new byte[bytes];
        random.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private String hash(String value) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    public record PendingAuthorization(
            UUID requestId,
            String clientName,
            String resourceUri,
            List<String> scopes,
            String redirectUri,
            String csrfToken,
            long expiresIn) {

        public PendingAuthorization {
            scopes = List.copyOf(scopes);
        }
    }

    private void requireAllowedScopes(List<String> scopes, OAuthClientDtos.ClientView client) {
        if (scopes.isEmpty()
                || scopes.size() > 50
                || scopes.stream()
                        .anyMatch(scope -> scope == null || scope.isBlank() || scope.length() > 128)
                || scopes.stream().distinct().count() != scopes.size()
                || !client.allowedScopes().containsAll(scopes))
            throw badRequest("Requested scopes are empty, invalid, duplicated, or not allowed");
    }
}
