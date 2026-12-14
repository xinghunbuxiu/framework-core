package io.framework.core.auth.oauth;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.observability.RuntimeEventRecorder;
import io.framework.core.observability.context.CorrelationContext;
import org.jooq.DSLContext;
import org.jooq.Record;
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
import java.util.Set;
import java.util.UUID;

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

        if (!client.grantTypes().contains("authorization_code")
            || !client.responseTypes().contains("code"))
            throw badRequest("OAuth client does not support authorization_code");
        if (redirectUri == null || !client.redirectUris().contains(redirectUri))
            throw badRequest("redirect_uri does not exactly match a registered URI");
        if (resourceUri == null || !client.allowedResources().contains(resourceUri))
            throw badRequest("resource is not registered for this OAuth client");
        if (!"S256".equals(codeChallengeMethod) || codeChallenge == null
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
        dsl.execute("""
            INSERT INTO fw_auth_oauth_pending_authorization
              (id,client_id,human_node_id,human_session_id,redirect_uri,resource_uri,
               scopes,code_challenge,code_challenge_method,state_value,csrf_token_hash,
               status,expires_at)
            VALUES (?,?,?,?,?,?,?::jsonb,?,'S256',?,?,'PENDING',
                    CURRENT_TIMESTAMP + (? * INTERVAL '1 second'))
            """, requestId, clientId, humanNodeId, sessionId, redirectUri, resourceUri,
            json(scopes), codeChallenge, state, hash(csrfToken), PENDING_TTL_SECONDS);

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
        Record pending = dsl.fetchOne("""
            SELECT id,client_id,human_node_id,human_session_id,redirect_uri,resource_uri,
                   scopes,code_challenge,code_challenge_method,state_value,csrf_token_hash,
                   status,expires_at
            FROM fw_auth_oauth_pending_authorization
            WHERE id=? AND human_node_id=? AND human_session_id=?
            FOR UPDATE
            """, requestId, humanNodeId, sessionId);
        if (pending == null || !"PENDING".equals(pending.get("status", String.class)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "OAuth authorization request is no longer pending");
        if (!pending.get("expires_at", OffsetDateTime.class).isAfter(OffsetDateTime.now())) {
            dsl.execute("""
                UPDATE fw_auth_oauth_pending_authorization
                SET status='EXPIRED',decided_at=CURRENT_TIMESTAMP
                WHERE id=? AND status='PENDING'
                """, requestId);
            throw new ResponseStatusException(HttpStatus.GONE, "OAuth authorization request has expired");
        }
        if (csrfToken == null || csrfToken.isBlank()
            || !MessageDigest.isEqual(
                pending.get("csrf_token_hash", String.class).getBytes(StandardCharsets.US_ASCII),
                hash(csrfToken).getBytes(StandardCharsets.US_ASCII)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "OAuth authorization CSRF validation failed");

        String redirectUri = pending.get("redirect_uri", String.class);
        String state = pending.get("state_value", String.class);
        if (!approved) {
            dsl.execute("""
                UPDATE fw_auth_oauth_pending_authorization
                SET status='DENIED',decided_at=CURRENT_TIMESTAMP
                WHERE id=? AND status='PENDING'
                """, requestId);
            emitAuth("OAUTH_CONSENT", RuntimeEventRecorder.Outcome.REJECTED, "CONSENT_DENIED",
                humanNodeId, null, "OAuth consent denied");
            return redirect(redirectUri, "error", "access_denied", state);
        }

        UUID grantId = UUID.randomUUID();
        // Grant client_id is the public OAuth client identifier, not the grant's UUID.
        String oauthClientId = pending.get("client_id", String.class);
        String resourceUri = pending.get("resource_uri", String.class);
        String scopesJson = pending.get("scopes", org.jooq.JSONB.class).data();

        int grantInserted = dsl.execute("""
            INSERT INTO fw_auth_oauth_grant
              (id,client_id,human_node_id,human_session_id,resource_uri,scopes,status,expires_at)
            SELECT ?,?,?,?, ?,?::jsonb,'ACTIVE',
                   LEAST(s.expires_at,CURRENT_TIMESTAMP + INTERVAL '30 days')
            FROM fw_auth_human_session s
            WHERE s.id=? AND s.human_identity_node_id=? AND s.status='ACTIVE'
              AND s.expires_at>CURRENT_TIMESTAMP
            """, grantId, oauthClientId, humanNodeId, sessionId, resourceUri,
            scopesJson, sessionId, humanNodeId);
        if (grantInserted != 1)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HUMAN session is no longer active");

        String code = randomToken(32);
        int codeInserted = dsl.execute("""
            INSERT INTO fw_auth_oauth_authorization_code
              (id,code_hash,grant_id,client_id,redirect_uri,code_challenge,
               code_challenge_method,resource_uri,scopes,expires_at)
            VALUES (?,?,?,?,?,?,'S256',?,?::jsonb,
                    CURRENT_TIMESTAMP + (? * INTERVAL '1 second'))
            """, UUID.randomUUID(), hash(code), grantId, oauthClientId, redirectUri,
            pending.get("code_challenge", String.class), resourceUri, scopesJson,
            AUTHORIZATION_CODE_TTL_SECONDS);
        if (codeInserted != 1) throw new IllegalStateException("OAuth authorization code was not persisted");

        dsl.execute("""
            UPDATE fw_auth_oauth_pending_authorization
            SET status='APPROVED',decided_at=CURRENT_TIMESTAMP
            WHERE id=? AND status='PENDING'
            """, requestId);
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
            return UUID.fromString(value == null ? "" : value.toString());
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
