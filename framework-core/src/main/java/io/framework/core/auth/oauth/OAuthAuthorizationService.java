package io.framework.core.auth.oauth;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticatedContext;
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
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static io.framework.core.auth.oauth.OAuthAuthTables.AUTHORIZATION_CODE;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_CHALLENGE;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_CHALLENGE_METHOD;
import static io.framework.core.auth.oauth.OAuthAuthTables.CODE_CLIENT_ID;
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
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_SCOPES;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_STATUS;
import static io.framework.core.auth.oauth.OAuthAuthTables.GRANT_TTL_DAYS;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_CLIENT_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_CODE_CHALLENGE;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_CODE_CHALLENGE_METHOD;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_CSRF_TOKEN_HASH;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_DECIDED_AT;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_EXPIRES_AT;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_HUMAN_NODE_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_HUMAN_SESSION_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_ID;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_REDIRECT_URI;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_RESOURCE_URI;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_SCOPES;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_STATE_VALUE;
import static io.framework.core.auth.oauth.OAuthAuthTables.PENDING_STATUS;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.least;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.val;

@Service
public class OAuthAuthorizationService {
    private static final long PENDING_TTL_SECONDS = 300;
    private static final long AUTHORIZATION_CODE_TTL_SECONDS = 60;

    private final DSLContext dsl;
    private final OAuthClientService clients;
    private final ObjectMapper mapper;
    private final SecureRandom random = new SecureRandom();
    @Autowired(required = false)
    private RuntimeEventRecorder runtimeEvents;

    public OAuthAuthorizationService(DSLContext dsl, OAuthClientService clients, ObjectMapper mapper) {
        this.dsl = dsl;
        this.clients = clients;
        this.mapper = mapper;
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
        String state
    ) {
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
        if (!OAuthCodes.PKCE_S256.equals(codeChallengeMethod) || codeChallenge == null
            || !codeChallenge.matches("[A-Za-z0-9_-]{43}"))
            throw badRequest("PKCE S256 code_challenge is required");
        if (state == null || state.isBlank() || state.length() > 512)
            throw badRequest("state is required and must not exceed 512 characters");

        List<String> scopes = requestedScopes == null ? List.of() : List.copyOf(requestedScopes);
        if (scopes.isEmpty() || scopes.size() > 50
            || scopes.stream().anyMatch(scope -> scope == null || scope.isBlank() || scope.length() > 128)
            || scopes.stream().distinct().count() != scopes.size()
            || !client.allowedScopes().containsAll(scopes))
            throw badRequest("Requested scopes are empty, invalid, duplicated, or not allowed");

        String csrfToken = randomToken(32);
        UUID requestId = UUID.randomUUID();
        dsl.insertInto(PENDING)
            .columns(
                PENDING_ID, PENDING_CLIENT_ID, PENDING_HUMAN_NODE_ID, PENDING_HUMAN_SESSION_ID,
                PENDING_REDIRECT_URI, PENDING_RESOURCE_URI, PENDING_SCOPES, PENDING_CODE_CHALLENGE,
                PENDING_CODE_CHALLENGE_METHOD, PENDING_STATE_VALUE, PENDING_CSRF_TOKEN_HASH,
                PENDING_STATUS, PENDING_EXPIRES_AT)
            .values(
                requestId, clientId, humanNodeId, sessionId, redirectUri, resourceUri,
                JSONB.function valueOf() { [native code] }(json(scopes)), codeChallenge, OAuthCodes.PKCE_S256, state, hash(csrfToken),
                OAuthPendingStatus.PENDING.code(),
                OffsetDateTime.now().plusSeconds(PENDING_TTL_SECONDS))
            .execute();

        return new PendingAuthorization(requestId, client.clientName(), resourceUri, scopes,
            redirectUri, csrfToken, PENDING_TTL_SECONDS);
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public String decide(
        AuthenticatedContext human,
        UUID requestId,
        String csrfToken,
        boolean approved
    ) {
        UUID humanNodeId = requireHuman(human);
        UUID sessionId = sessionId(human);
        Record pending = dsl.select(
                PENDING_ID, PENDING_CLIENT_ID, PENDING_HUMAN_NODE_ID, PENDING_HUMAN_SESSION_ID,
                PENDING_REDIRECT_URI, PENDING_RESOURCE_URI, PENDING_SCOPES, PENDING_CODE_CHALLENGE,
                PENDING_CODE_CHALLENGE_METHOD, PENDING_STATE_VALUE, PENDING_CSRF_TOKEN_HASH,
                PENDING_STATUS, PENDING_EXPIRES_AT)
            .from(PENDING)
            .where(PENDING_ID.eq(requestId)
                .and(PENDING_HUMAN_NODE_ID.eq(humanNodeId))
                .and(PENDING_HUMAN_SESSION_ID.eq(sessionId)))
            .forUpdate()
            .fetchOne();
        if (pending == null || !OAuthPendingStatus.PENDING.matches(pending.get(PENDING_STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "OAuth authorization request is no longer pending");
        if (!pending.get(PENDING_EXPIRES_AT).isAfter(OffsetDateTime.now())) {
            dsl.update(PENDING)
                .set(PENDING_STATUS, OAuthPendingStatus.EXPIRED.code())
                .set(PENDING_DECIDED_AT, currentOffsetDateTime())
                .where(PENDING_ID.eq(requestId)
                    .and(PENDING_STATUS.eq(OAuthPendingStatus.PENDING.code())))
                .execute();
            throw new ResponseStatusException(HttpStatus.GONE, "OAuth authorization request has expired");
        }
        if (csrfToken == null || csrfToken.isBlank()
            || !MessageDigest.isEqual(
                pending.get(PENDING_CSRF_TOKEN_HASH).getBytes(StandardCharsets.US_ASCII),
                hash(csrfToken).getBytes(StandardCharsets.US_ASCII)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "OAuth authorization CSRF validation failed");

        String redirectUri = pending.get(PENDING_REDIRECT_URI);
        String state = pending.get(PENDING_STATE_VALUE);
        if (!approved) {
            dsl.update(PENDING)
                .set(PENDING_STATUS, OAuthPendingStatus.DENIED.code())
                .set(PENDING_DECIDED_AT, currentOffsetDateTime())
                .where(PENDING_ID.eq(requestId)
                    .and(PENDING_STATUS.eq(OAuthPendingStatus.PENDING.code())))
                .execute();
            emitAuth("OAUTH_CONSENT", RuntimeEventRecorder.Outcome.REJECTED, "CONSENT_DENIED",
                humanNodeId, null, "OAuth consent denied");
            return redirect(redirectUri, "error", "access_denied", state);
        }

        UUID grantId = UUID.randomUUID();
        // Grant client_id is the public OAuth client identifier, not the grant's UUID.
        String oauthClientId = pending.get(PENDING_CLIENT_ID);
        String resourceUri = pending.get(PENDING_RESOURCE_URI);
        JSONB scopes = pending.get(PENDING_SCOPES);

        Table<?> s = FW_AUTH_HUMAN_SESSION.as("s");
        var sId = field(name("s", "id"), UUID.class);
        var sIdentityNodeId = field(name("s", "human_identity_node_id"), UUID.class);
        var sStatus = field(name("s", "status"), String.class);
        var sExpiresAt = field(name("s", "expires_at"), OffsetDateTime.class);

        int grantInserted = dsl.insertInto(GRANT)
            .columns(
                GRANT_ID, GRANT_CLIENT_ID, GRANT_HUMAN_NODE_ID, GRANT_HUMAN_SESSION_ID,
                GRANT_RESOURCE_URI, GRANT_SCOPES, GRANT_STATUS, GRANT_EXPIRES_AT)
            .select(select(
                    val(grantId),
                    val(oauthClientId),
                    val(humanNodeId),
                    val(sessionId),
                    val(resourceUri),
                    val(scopes),
                    val(OAuthGrantStatus.ACTIVE.code()),
                    least(sExpiresAt, val(OffsetDateTime.now().plusDays(GRANT_TTL_DAYS))))
                .from(s)
                .where(sId.eq(sessionId)
                    .and(sIdentityNodeId.eq(humanNodeId))
                    .and(sStatus.eq(HumanSessionStatus.ACTIVE.code()))
                    .and(sExpiresAt.gt(currentOffsetDateTime()))))
            .execute();
        if (grantInserted != 1)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HUMAN session is no longer active");

        String code = randomToken(32);
        int codeInserted = dsl.insertInto(AUTHORIZATION_CODE)
            .columns(
                CODE_ID, CODE_HASH, CODE_GRANT_ID, CODE_CLIENT_ID, CODE_REDIRECT_URI,
                CODE_CHALLENGE, CODE_CHALLENGE_METHOD, CODE_RESOURCE_URI, CODE_SCOPES, CODE_EXPIRES_AT)
            .values(
                UUID.randomUUID(), hash(code), grantId, oauthClientId, redirectUri,
                pending.get(PENDING_CODE_CHALLENGE), OAuthCodes.PKCE_S256, resourceUri, scopes,
                OffsetDateTime.now().plusSeconds(AUTHORIZATION_CODE_TTL_SECONDS))
            .execute();
        if (codeInserted != 1) throw new IllegalStateException("OAuth authorization code was not persisted");

        dsl.update(PENDING)
            .set(PENDING_STATUS, OAuthPendingStatus.APPROVED.code())
            .set(PENDING_DECIDED_AT, currentOffsetDateTime())
            .where(PENDING_ID.eq(requestId)
                .and(PENDING_STATUS.eq(OAuthPendingStatus.PENDING.code())))
            .execute();
        emitAuth("OAUTH_CONSENT", RuntimeEventRecorder.Outcome.SUCCEEDED, "CONSENT_APPROVED",
            humanNodeId, null, "OAuth consent approved");
        return redirect(redirectUri, "code", code, state);
    }

    private void emitAuth(String operation, RuntimeEventRecorder.Outcome outcome, String reasonCode,
                          UUID humanNodeId, Integer httpStatus, String diagnostic) {
        if (runtimeEvents == null) return;
        runtimeEvents.recordAuthEvent(CorrelationContext.current(), "OAUTH", operation, outcome,
            reasonCode, humanNodeId, null, httpStatus, diagnostic);
    }

    private String redirect(String redirectUri, String key, String value, String state) {
        return UriComponentsBuilder.fromUriString(redirectUri)
            .queryParam(key, value)
            .queryParam("state", state)
            .build().encode().toUriString();
    }

    private UUID requireHuman(AuthenticatedContext context) {
        if (context == null || context.humanNodeId() == null)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HUMAN browser session is required");
        return context.humanNodeId();
    }

    private UUID sessionId(AuthenticatedContext context) {
        try {
            Object value = context.attributes().get("sessionId");
            return UUID.fromString(value == null ? "" : value.function toString() { [native code] }());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HUMAN browser session is invalid");
        }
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

    public record PendingAuthorization(
        UUID requestId,
        String clientName,
        String resourceUri,
        List<String> scopes,
        String redirectUri,
        String csrfToken,
        long expiresIn
    ) {}
}
