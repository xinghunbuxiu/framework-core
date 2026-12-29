package io.framework.auth.internal.human;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_REFRESH_TOKEN;
import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.security.CorrelationContext;
import io.framework.auth.internal.oauth.OAuthTokenService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class HumanRefreshTokenService {
    private final DSLContext dsl;
    private final HumanSessionService sessions;
    private final OAuthTokenService oauthTokens;
    private final HumanSessionAuditRepository sessionAudit;
    private final HumanRefreshTokenAuditRepository refreshAudit;
    private final SecureRandom random = new SecureRandom();

    public HumanRefreshTokenService(
            DSLContext dsl,
            HumanSessionService sessions,
            OAuthTokenService oauthTokens,
            HumanSessionAuditRepository sessionAudit,
            HumanRefreshTokenAuditRepository refreshAudit) {
        this.dsl = dsl;
        this.sessions = sessions;
        this.oauthTokens = oauthTokens;
        this.sessionAudit = sessionAudit;
        this.refreshAudit = refreshAudit;
    }

    @Transactional
    public String issue(UUID sessionId) {
        String raw = generateToken();
        UUID tokenId = UUID.randomUUID();
        Record session =
                dsl.select(
                                FW_AUTH_HUMAN_SESSION.ID,
                                FW_AUTH_HUMAN_SESSION.HUMAN_IDENTITY_NODE_ID,
                                FW_AUTH_HUMAN_SESSION.EXPIRES_AT)
                        .from(FW_AUTH_HUMAN_SESSION)
                        .where(
                                FW_AUTH_HUMAN_SESSION
                                        .ID
                                        .eq(sessionId)
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.STATUS.eq(
                                                        HumanSessionStatus.ACTIVE.code()))
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.EXPIRES_AT.gt(
                                                        currentOffsetDateTime())))
                        .forUpdate()
                        .fetchOne();
        if (session == null) throw unauthorized();

        dsl.insertInto(FW_AUTH_HUMAN_REFRESH_TOKEN)
                .columns(
                        FW_AUTH_HUMAN_REFRESH_TOKEN.ID,
                        FW_AUTH_HUMAN_REFRESH_TOKEN.SESSION_ID,
                        FW_AUTH_HUMAN_REFRESH_TOKEN.TOKEN_HASH,
                        FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT)
                .values(
                        tokenId,
                        sessionId,
                        hash(raw),
                        session.get(FW_AUTH_HUMAN_SESSION.EXPIRES_AT))
                .execute();
        refreshAudit.appendIssued(
                tokenId,
                sessionId,
                session.get(FW_AUTH_HUMAN_SESSION.HUMAN_IDENTITY_NODE_ID),
                CorrelationContext.current());
        return raw;
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public Rotation rotate(String presentedToken) {
        if (presentedToken == null || presentedToken.isBlank()) throw unauthorized();
        String tokenHash = hash(presentedToken);
        Record tokenReference =
                dsl.select(FW_AUTH_HUMAN_REFRESH_TOKEN.ID, FW_AUTH_HUMAN_REFRESH_TOKEN.SESSION_ID)
                        .from(FW_AUTH_HUMAN_REFRESH_TOKEN)
                        .where(FW_AUTH_HUMAN_REFRESH_TOKEN.TOKEN_HASH.eq(tokenHash))
                        .fetchOne();
        if (tokenReference == null) throw unauthorized();

        UUID tokenId = tokenReference.get(FW_AUTH_HUMAN_REFRESH_TOKEN.ID);
        UUID sessionId = tokenReference.get(FW_AUTH_HUMAN_REFRESH_TOKEN.SESSION_ID);
        Record session =
                dsl.select(
                                FW_AUTH_HUMAN_SESSION.ID,
                                FW_AUTH_HUMAN_SESSION.HUMAN_IDENTITY_NODE_ID,
                                FW_AUTH_HUMAN_SESSION.EXPIRES_AT)
                        .from(FW_AUTH_HUMAN_SESSION)
                        .where(FW_AUTH_HUMAN_SESSION.ID.eq(sessionId))
                        .forUpdate()
                        .fetchOne();
        if (session == null) throw unauthorized();

        var notExpired = FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT.gt(currentOffsetDateTime());
        Record row =
                dsl.select(
                                FW_AUTH_HUMAN_REFRESH_TOKEN.ID,
                                FW_AUTH_HUMAN_REFRESH_TOKEN.SESSION_ID,
                                FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS,
                                FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT,
                                org.jooq.impl.DSL.field(notExpired))
                        .from(FW_AUTH_HUMAN_REFRESH_TOKEN)
                        .where(
                                FW_AUTH_HUMAN_REFRESH_TOKEN
                                        .ID
                                        .eq(tokenId)
                                        .and(FW_AUTH_HUMAN_REFRESH_TOKEN.TOKEN_HASH.eq(tokenHash)))
                        .forUpdate()
                        .fetchOne();
        if (row == null) throw unauthorized();
        String status = row.get(FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS);
        if (HumanRefreshTokenStatus.ROTATED.matches(status)) {
            revokeForSecurity(
                    sessionId,
                    HumanSessionAuditRepository.SecurityRevocationReason.REFRESH_REUSE_DETECTED);
            throw unauthorized();
        }
        if (!HumanRefreshTokenStatus.ACTIVE.matches(status)
                || !Boolean.TRUE.equals(row.get(org.jooq.impl.DSL.field(notExpired)))) {
            throw unauthorized();
        }

        io.framework.api.auth.HumanPrincipal principal = sessions.validate(sessionId);
        String replacement = generateToken();
        UUID replacementId = UUID.randomUUID();
        int updated =
                dsl.update(FW_AUTH_HUMAN_REFRESH_TOKEN)
                        .set(
                                FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS,
                                HumanRefreshTokenStatus.ROTATED.code())
                        .set(FW_AUTH_HUMAN_REFRESH_TOKEN.CONSUMED_AT, currentOffsetDateTime())
                        .set(FW_AUTH_HUMAN_REFRESH_TOKEN.REPLACED_BY_ID, replacementId)
                        .where(
                                FW_AUTH_HUMAN_REFRESH_TOKEN
                                        .ID
                                        .eq(tokenId)
                                        .and(
                                                FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS.eq(
                                                        HumanRefreshTokenStatus.ACTIVE.code())))
                        .execute();
        if (updated != 1) {
            revokeForSecurity(
                    sessionId,
                    HumanSessionAuditRepository.SecurityRevocationReason.REFRESH_ROTATION_CONFLICT);
            throw unauthorized();
        }

        dsl.insertInto(FW_AUTH_HUMAN_REFRESH_TOKEN)
                .columns(
                        FW_AUTH_HUMAN_REFRESH_TOKEN.ID,
                        FW_AUTH_HUMAN_REFRESH_TOKEN.SESSION_ID,
                        FW_AUTH_HUMAN_REFRESH_TOKEN.TOKEN_HASH,
                        FW_AUTH_HUMAN_REFRESH_TOKEN.EXPIRES_AT)
                .values(
                        replacementId,
                        sessionId,
                        hash(replacement),
                        session.get(FW_AUTH_HUMAN_SESSION.EXPIRES_AT))
                .execute();
        refreshAudit.appendRotated(
                tokenId,
                replacementId,
                sessionId,
                principal.humanIdentityNodeId(),
                CorrelationContext.current());
        return new Rotation(sessionId, principal, replacement);
    }

    @Transactional
    public void revokePresentedToken(
            String presentedToken, HumanSessionAuditRepository.RevocationReason reason) {
        if (presentedToken == null || presentedToken.isBlank()) return;
        var session = FW_AUTH_HUMAN_SESSION.as("session");
        var refresh = FW_AUTH_HUMAN_REFRESH_TOKEN.as("refresh");
        Record row =
                dsl.select(refresh.SESSION_ID, session.HUMAN_IDENTITY_NODE_ID)
                        .from(refresh)
                        .join(session)
                        .on(session.ID.eq(refresh.SESSION_ID))
                        .where(refresh.TOKEN_HASH.eq(hash(presentedToken)))
                        .fetchOne();
        if (row != null) {
            revokeFamily(
                    row.get(refresh.SESSION_ID),
                    row.get(session.HUMAN_IDENTITY_NODE_ID),
                    reason,
                    null);
        }
    }

    @Transactional
    public void revokeForHumanLogout(UUID sessionId, UUID actorHumanNodeId) {
        revokeFamily(
                sessionId,
                actorHumanNodeId,
                HumanSessionAuditRepository.RevocationReason.USER_LOGOUT,
                null);
    }

    @Transactional
    public void revokeAllForCredentialPasswordChange(UUID credentialId) {
        var sessionIds =
                dsl.select(FW_AUTH_HUMAN_SESSION.ID)
                        .from(FW_AUTH_HUMAN_SESSION)
                        .where(
                                FW_AUTH_HUMAN_SESSION
                                        .HUMAN_CREDENTIAL_ID
                                        .eq(credentialId)
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.STATUS.eq(
                                                        HumanSessionStatus.ACTIVE.code())))
                        .orderBy(FW_AUTH_HUMAN_SESSION.ID)
                        .fetch(FW_AUTH_HUMAN_SESSION.ID);
        for (UUID sessionId : sessionIds) {
            revokeFamily(
                    sessionId,
                    null,
                    null,
                    HumanSessionAuditRepository.SecurityRevocationReason.PASSWORD_CHANGED);
        }
    }

    /** ACTIVE refresh tokens for a session → EXPIRED + audit (ADR-0169 natural expiry cascade). */
    @Transactional
    public int expireActiveForSession(UUID sessionId, UUID humanNodeId) {
        if (sessionId == null || humanNodeId == null) return 0;
        var activeTokens =
                dsl.select(FW_AUTH_HUMAN_REFRESH_TOKEN.ID)
                        .from(FW_AUTH_HUMAN_REFRESH_TOKEN)
                        .where(
                                FW_AUTH_HUMAN_REFRESH_TOKEN
                                        .SESSION_ID
                                        .eq(sessionId)
                                        .and(
                                                FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS.eq(
                                                        HumanRefreshTokenStatus.ACTIVE.code())))
                        .orderBy(FW_AUTH_HUMAN_REFRESH_TOKEN.ID)
                        .forUpdate()
                        .fetch();
        int expired = 0;
        for (Record token : activeTokens) {
            UUID tokenId = token.get(FW_AUTH_HUMAN_REFRESH_TOKEN.ID);
            int changed =
                    dsl.update(FW_AUTH_HUMAN_REFRESH_TOKEN)
                            .set(
                                    FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS,
                                    HumanRefreshTokenStatus.EXPIRED.code())
                            .where(
                                    FW_AUTH_HUMAN_REFRESH_TOKEN
                                            .ID
                                            .eq(tokenId)
                                            .and(
                                                    FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS.eq(
                                                            HumanRefreshTokenStatus.ACTIVE.code())))
                            .execute();
            if (changed != 1) continue;
            refreshAudit.appendSystemExpired(
                    tokenId, sessionId, humanNodeId, CorrelationContext.current());
            expired++;
        }
        return expired;
    }

    private void revokeForSecurity(
            UUID sessionId, HumanSessionAuditRepository.SecurityRevocationReason reason) {
        revokeFamily(sessionId, null, null, reason);
    }

    private void revokeFamily(
            UUID sessionId,
            UUID actorHumanNodeId,
            HumanSessionAuditRepository.RevocationReason humanReason,
            HumanSessionAuditRepository.SecurityRevocationReason securityReason) {
        Record session =
                dsl.select(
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

        int sessionRevoked =
                dsl.update(FW_AUTH_HUMAN_SESSION)
                        .set(FW_AUTH_HUMAN_SESSION.STATUS, HumanSessionStatus.REVOKED.code())
                        .set(FW_AUTH_HUMAN_SESSION.REVOKED_AT, currentOffsetDateTime())
                        .set(FW_AUTH_HUMAN_SESSION.UPDATED_AT, currentOffsetDateTime())
                        .where(
                                FW_AUTH_HUMAN_SESSION
                                        .ID
                                        .eq(sessionId)
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.STATUS.eq(
                                                        HumanSessionStatus.ACTIVE.code())))
                        .execute();
        if (sessionRevoked == 1) {
            if (humanReason != null) {
                sessionAudit.appendHumanRevoked(
                        sessionId,
                        humanNodeId,
                        credentialId,
                        humanReason,
                        CorrelationContext.current());
            } else {
                sessionAudit.appendSystemRevoked(
                        sessionId,
                        humanNodeId,
                        credentialId,
                        securityReason,
                        CorrelationContext.current());
            }
        }
        var activeTokens =
                dsl.select(FW_AUTH_HUMAN_REFRESH_TOKEN.ID)
                        .from(FW_AUTH_HUMAN_REFRESH_TOKEN)
                        .where(
                                FW_AUTH_HUMAN_REFRESH_TOKEN
                                        .SESSION_ID
                                        .eq(sessionId)
                                        .and(
                                                FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS.eq(
                                                        HumanRefreshTokenStatus.ACTIVE.code())))
                        .orderBy(FW_AUTH_HUMAN_REFRESH_TOKEN.ID)
                        .forUpdate()
                        .fetch();
        for (Record token : activeTokens) {
            UUID tokenId = token.get(FW_AUTH_HUMAN_REFRESH_TOKEN.ID);
            int tokenRevoked =
                    dsl.update(FW_AUTH_HUMAN_REFRESH_TOKEN)
                            .set(
                                    FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS,
                                    HumanRefreshTokenStatus.REVOKED.code())
                            .where(
                                    FW_AUTH_HUMAN_REFRESH_TOKEN
                                            .ID
                                            .eq(tokenId)
                                            .and(
                                                    FW_AUTH_HUMAN_REFRESH_TOKEN.STATUS.eq(
                                                            HumanRefreshTokenStatus.ACTIVE.code())))
                            .execute();
            if (tokenRevoked == 1) {
                if (humanReason != null) {
                    refreshAudit.appendHumanRevoked(
                            tokenId,
                            sessionId,
                            humanNodeId,
                            humanReason,
                            CorrelationContext.current());
                } else {
                    refreshAudit.appendSystemRevoked(
                            tokenId,
                            sessionId,
                            humanNodeId,
                            securityReason,
                            CorrelationContext.current());
                }
            }
        }
        // HUMAN session teardown must also hard-revoke delegated OAuth grants for that session.
        oauthTokens.revokeGrantsBoundToHumanSession(sessionId);
    }

    private String generateToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String hash(String token) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(token.getBytes(StandardCharsets.US_ASCII));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot hash HUMAN refresh token", e);
        }
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "Invalid or expired HUMAN refresh token");
    }

    public record Rotation(
            UUID sessionId, io.framework.api.auth.HumanPrincipal principal, String refreshToken) {}
}
