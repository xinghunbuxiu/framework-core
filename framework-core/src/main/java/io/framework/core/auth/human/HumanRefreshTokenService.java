package io.framework.core.auth.human;

import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_REFRESH_TOKEN;

import io.framework.core.auth.oauth.OAuthTokenService;
import io.framework.core.observability.RuntimeEventRecorder;
import io.framework.core.observability.context.CorrelationContext;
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
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.UUID;

import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.val;

@Service
public class HumanRefreshTokenService {
    private final DSLContext dsl;
    private final HumanSessionService sessions;
    private final OAuthTokenService oauthTokens;
    private final HumanSessionAuditRepository sessionAudit;
    private final SecureRandom random = new SecureRandom();
    @Autowired(required = false)
    private RuntimeEventRecorder runtimeEvents;

    public HumanRefreshTokenService(DSLContext dsl, HumanSessionService sessions,
                                    OAuthTokenService oauthTokens, HumanSessionAuditRepository sessionAudit) {
        this.dsl = dsl;
        this.sessions = sessions;
        this.oauthTokens = oauthTokens;
        this.sessionAudit = sessionAudit;
    }

    @Transactional
    public String issue(UUID sessionId) {
        String raw = generateToken();
        var s = FW_AUTH_HUMAN_SESSION.as("s");
        int inserted = dsl.insertInto(FW_AUTH_HUMAN_REFRESH_TOKEN)
            .columns(FW_AUTH_HUMAN_REFRESH_TOKEN.ID, FW_AUTH_HUMAN_REFRESH_TOKEN.SESSION_ID, FW_AUTH_HUMAN_REFRESH_TOKEN.TOKEN_HASH, FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT)
            .select(select(val(UUID.randomUUID()), s.ID, val(hash(raw)), s.EXPIRES_AT)
                .from(s)
                .where(s.ID.eq(sessionId)
                    .and(s.STATUS.eq(HumanSessionStatus.ACTIVE.code()))
                    .and(s.EXPIRES_AT.gt(currentOffsetDateTime()))))
            .execute();
        if (inserted != 1) throw unauthorized();
        return raw;
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public Rotation rotate(String presentedToken) {
        if (presentedToken == null || presentedToken.isBlank()) throw unauthorized();
        Record row = dsl.select(
                FW_AUTH_HUMAN_REFRESH_TOKEN.ID, FW_AUTH_HUMAN_REFRESH_TOKEN.SESSION_ID, FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS, FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT,
                FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT.gt(currentOffsetDateTime()).as("not_expired"))
            .from(FW_AUTH_HUMAN_REFRESH_TOKEN)
            .where(FW_AUTH_HUMAN_REFRESH_TOKEN.TOKEN_HASH.eq(hash(presentedToken)))
            .forUpdate()
            .fetchOne();
        if (row == null) throw unauthorized();

        UUID tokenId = row.get(FW_AUTH_HUMAN_REFRESH_TOKEN.ID);
        UUID sessionId = row.get(FW_AUTH_HUMAN_REFRESH_TOKEN.SESSION_ID);
        String status = row.get(FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS);
        if (HumanRefreshTokenStatus.ROTATED.matches(status)) {
            revokeForSecurity(sessionId,
                HumanSessionAuditRepository.SecurityRevocationReason.REFRESH_REUSE_DETECTED);
            emitAuth("HUMAN_REFRESH_REUSE", RuntimeEventRecorder.Outcome.REJECTED,
                "REFRESH_REUSE_DETECTED", HttpStatus.UNAUTHORIZED.value(),
                "HUMAN refresh token reuse revoked session family");
            throw unauthorized();
        }
        if (!HumanRefreshTokenStatus.ACTIVE.matches(status)
            || !Boolean.TRUE.equals(row.get("not_expired", Boolean.class))) {
            throw unauthorized();
        }

        HumanCredentialDtos.HumanPrincipal principal = sessions.validate(sessionId);
        String replacement = generateToken();
        UUID replacementId = UUID.randomUUID();
        int updated = dsl.update(FW_AUTH_HUMAN_REFRESH_TOKEN)
            .set(FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS, HumanRefreshTokenStatus.ROTATED.code())
            .set(FW_AUTH_HUMAN_REFRESH_TOKEN.CONSUMED_AT, currentOffsetDateTime())
            .set(FW_AUTH_HUMAN_REFRESH_TOKEN.REPLACED_BY_ID, replacementId)
            .where(FW_AUTH_HUMAN_REFRESH_TOKEN.ID.eq(tokenId)
                .and(FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS.eq(HumanRefreshTokenStatus.ACTIVE.code())))
            .execute();
        if (updated != 1) {
            revokeForSecurity(sessionId,
                HumanSessionAuditRepository.SecurityRevocationReason.REFRESH_ROTATION_CONFLICT);
            throw unauthorized();
        }

        var s = FW_AUTH_HUMAN_SESSION.as("s");
        int inserted = dsl.insertInto(FW_AUTH_HUMAN_REFRESH_TOKEN)
            .columns(FW_AUTH_HUMAN_REFRESH_TOKEN.ID, FW_AUTH_HUMAN_REFRESH_TOKEN.SESSION_ID, FW_AUTH_HUMAN_REFRESH_TOKEN.TOKEN_HASH, FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT)
            .select(select(val(replacementId), s.ID, val(hash(replacement)), s.EXPIRES_AT)
                .from(s)
                .where(s.ID.eq(sessionId)
                    .and(s.STATUS.eq(HumanSessionStatus.ACTIVE.code()))
                    .and(s.EXPIRES_AT.gt(currentOffsetDateTime()))))
            .execute();
        if (inserted != 1) throw unauthorized();
        return new Rotation(sessionId, principal, replacement);
    }

    @Transactional
    public void revokePresentedToken(String presentedToken,
                                     HumanSessionAuditRepository.RevocationReason reason) {
        if (presentedToken == null || presentedToken.isBlank()) return;
        var session = FW_AUTH_HUMAN_SESSION.as("session");
        var refresh = FW_AUTH_HUMAN_REFRESH_TOKEN.as("refresh");
        Record row = dsl.select(refresh.SESSION_ID, session.HUMAN_IDENTITY_NODE_ID)
            .from(refresh)
            .join(session).on(session.ID.eq(refresh.SESSION_ID))
            .where(refresh.TOKEN_HASH.eq(hash(presentedToken)))
            .forUpdate()
            .fetchOne();
        if (row != null) {
            revokeFamily(row.get(refresh.SESSION_ID), row.get(session.HUMAN_IDENTITY_NODE_ID),
                reason, null);
        }
    }

    @Transactional
    public void revokeForHumanLogout(UUID sessionId, UUID actorHumanNodeId) {
        revokeFamily(sessionId, actorHumanNodeId,
            HumanSessionAuditRepository.RevocationReason.USER_LOGOUT, null);
    }

    private void revokeForSecurity(UUID sessionId,
                                   HumanSessionAuditRepository.SecurityRevocationReason reason) {
        revokeFamily(sessionId, null, null, reason);
    }

    private void revokeFamily(UUID sessionId, UUID actorHumanNodeId,
                              HumanSessionAuditRepository.RevocationReason humanReason,
                              HumanSessionAuditRepository.SecurityRevocationReason securityReason) {
        Record session = dsl.select(
                FW_AUTH_HUMAN_SESSION.ID,
                FW_AUTH_HUMAN_SESSION.HUMAN_IDENTITY_NODE_ID,
                FW_AUTH_HUMAN_SESSION.HUMAN_CREDENTIAL_ID)
            .from(FW_AUTH_HUMAN_SESSION)
            .where(FW_AUTH_HUMAN_SESSION.ID.eq(sessionId))
            .forUpdate()
            .fetchOne();
        if (session == null) return;
        UUID humanNodeId = session.get(FW_AUTH_HUMAN_SESSION.HUMAN_IDENTITY_NODE_ID);
        UUID credentialId = session.get(FW_AUTH_HUMAN_SESSION.HUMAN_CREDENTIAL_ID);
        if (humanReason != null && !humanNodeId.equals(actorHumanNodeId)) throw unauthorized();

        int sessionRevoked = dsl.update(FW_AUTH_HUMAN_SESSION)
            .set(FW_AUTH_HUMAN_SESSION.STATUS, HumanSessionStatus.REVOKED.code())
            .set(FW_AUTH_HUMAN_SESSION.REVOKED_AT, currentOffsetDateTime())
            .set(FW_AUTH_HUMAN_SESSION.UPDATED_AT, currentOffsetDateTime())
            .where(FW_AUTH_HUMAN_SESSION.ID.eq(sessionId)
                .and(FW_AUTH_HUMAN_SESSION.STATUS.eq(HumanSessionStatus.ACTIVE.code())))
            .execute();
        if (sessionRevoked == 1) {
            if (humanReason != null) {
                sessionAudit.appendHumanRevoked(sessionId, humanNodeId, credentialId,
                    humanReason, CorrelationContext.current());
            } else {
                sessionAudit.appendSystemRevoked(sessionId, humanNodeId, credentialId,
                    securityReason, CorrelationContext.current());
            }
        }
        dsl.update(FW_AUTH_HUMAN_REFRESH_TOKEN)
            .set(FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS, HumanRefreshTokenStatus.REVOKED.code())
            .where(FW_AUTH_HUMAN_REFRESH_TOKEN.SESSION_ID.eq(sessionId)
                .and(FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS.eq(HumanRefreshTokenStatus.ACTIVE.code())))
            .execute();
        // HUMAN session teardown must also hard-revoke delegated OAuth grants for that session.
        oauthTokens.revokeGrantsBoundToHumanSession(sessionId);
        emitAuth("HUMAN_SESSION_REVOKE", RuntimeEventRecorder.Outcome.SUCCEEDED,
            humanReason != null ? humanReason.code() : securityReason.code(),
            null, "HUMAN session family revoked");
    }

    private void emitAuth(String operation, RuntimeEventRecorder.Outcome outcome,
                          String reasonCode, Integer httpStatus, String diagnostic) {
        if (runtimeEvents == null) return;
        runtimeEvents.recordAuthEvent(CorrelationContext.current(), "AUTH", operation, outcome,
            reasonCode, null, null, httpStatus);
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
