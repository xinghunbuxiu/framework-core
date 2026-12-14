package io.framework.core.auth.human;

import io.framework.core.observability.RuntimeEventRecorder;
import io.framework.core.observability.context.CorrelationContext;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

import io.framework.core.auth.oauth.OAuthTokenService;
@Service
public class HumanRefreshTokenService {
    private final DSLContext dsl;
    private final HumanSessionService sessions;
    private final OAuthTokenService oauthTokens;
    private final SecureRandom random = new SecureRandom();
    @Autowired(required = false)
    private RuntimeEventRecorder runtimeEvents;

    public HumanRefreshTokenService(DSLContext dsl, HumanSessionService sessions,
                                    OAuthTokenService oauthTokens) {
        this.dsl = dsl;
        this.sessions = sessions;
        this.oauthTokens = oauthTokens;
    }

    @Transactional
    public String issue(UUID sessionId) {
        String raw = generateToken();
        int inserted = dsl.execute("""
            INSERT INTO fw_auth_human_refresh_token(id,session_id,token_hash,expires_at)
            SELECT ?,s.id,?,s.expires_at
            FROM fw_auth_human_session s
            WHERE s.id=? AND s.status='ACTIVE' AND s.expires_at>CURRENT_TIMESTAMP
            """, UUID.randomUUID(), hash(raw), sessionId);
        if (inserted != 1) throw unauthorized();
        return raw;
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public Rotation rotate(String presentedToken) {
        if (presentedToken == null || presentedToken.isBlank()) throw unauthorized();
        Record row = dsl.fetchOne("""
            SELECT id,session_id,status,expires_at,(expires_at>CURRENT_TIMESTAMP) AS not_expired
            FROM fw_auth_human_refresh_token
            WHERE token_hash=?
            FOR UPDATE
            """, hash(presentedToken));
        if (row == null) throw unauthorized();

        UUID tokenId = row.get("id", UUID.class);
        UUID sessionId = row.get("session_id", UUID.class);
        String status = row.get("status", String.class);
        if ("ROTATED".equals(status)) {
            revokeFamily(sessionId);
            emitAuth("HUMAN_REFRESH_REUSE", RuntimeEventRecorder.Outcome.REJECTED,
                "REFRESH_REUSE_DETECTED", HttpStatus.UNAUTHORIZED.value(),
                "HUMAN refresh token reuse revoked session family");
            throw unauthorized();
        }
        if (!"ACTIVE".equals(status) || !Boolean.TRUE.equals(row.get("not_expired", Boolean.class))) {
            throw unauthorized();
        }

        HumanCredentialDtos.HumanPrincipal principal = sessions.validate(sessionId);
        String replacement = generateToken();
        UUID replacementId = UUID.randomUUID();
        int updated = dsl.execute("""
            UPDATE fw_auth_human_refresh_token
            SET status='ROTATED',consumed_at=CURRENT_TIMESTAMP,replaced_by_id=?
            WHERE id=? AND status='ACTIVE'
            """, replacementId, tokenId);
        if (updated != 1) {
            revokeFamily(sessionId);
            throw unauthorized();
        }
        int inserted = dsl.execute("""
            INSERT INTO fw_auth_human_refresh_token(id,session_id,token_hash,expires_at)
            SELECT ?,s.id,?,s.expires_at
            FROM fw_auth_human_session s
            WHERE s.id=? AND s.status='ACTIVE' AND s.expires_at>CURRENT_TIMESTAMP
            """, replacementId, hash(replacement), sessionId);
        if (inserted != 1) throw unauthorized();
        return new Rotation(sessionId, principal, replacement);
    }

    @Transactional
    public void revokePresentedToken(String presentedToken) {
        if (presentedToken == null || presentedToken.isBlank()) return;
        Record row = dsl.fetchOne("""
            SELECT session_id FROM fw_auth_human_refresh_token WHERE token_hash=?
            """, hash(presentedToken));
        if (row != null) revokeFamily(row.get("session_id", UUID.class));
    }

    @Transactional
    public void revokeFamily(UUID sessionId) {
        dsl.execute("""
            UPDATE fw_auth_human_session
            SET status='REVOKED',revoked_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND status='ACTIVE'
            """, sessionId);
        dsl.execute("""
            UPDATE fw_auth_human_refresh_token
            SET status='REVOKED'
            WHERE session_id=? AND status='ACTIVE'
            """, sessionId);
        // HUMAN session teardown must also hard-revoke delegated OAuth grants for that session.
        oauthTokens.revokeGrantsBoundToHumanSession(sessionId);
        emitAuth("HUMAN_SESSION_REVOKE", RuntimeEventRecorder.Outcome.SUCCEEDED,
            "SESSION_FAMILY_REVOKED", null, "HUMAN session family revoked");
    }

    private void emitAuth(String operation, RuntimeEventRecorder.Outcome outcome,
                          String reasonCode, Integer httpStatus, String diagnostic) {
        if (runtimeEvents == null) return;
        runtimeEvents.recordAuthEvent(CorrelationContext.current(), "AUTH", operation, outcome,
            reasonCode, null, null, httpStatus, diagnostic);
    }

    private String generateToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.US_ASCII));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot hash HUMAN refresh token", e);
        }
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired HUMAN refresh token");
    }

    public record Rotation(UUID sessionId, HumanCredentialDtos.HumanPrincipal principal, String refreshToken) {}
}
