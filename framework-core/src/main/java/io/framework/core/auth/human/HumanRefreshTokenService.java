package io.framework.core.auth.human;

import io.framework.core.auth.oauth.OAuthTokenService;
import io.framework.core.observability.RuntimeEventRecorder;
import io.framework.core.observability.context.CorrelationContext;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Table;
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

import static io.framework.core.auth.human.HumanAuthTables.REFRESH_CONSUMED_AT;
import static io.framework.core.auth.human.HumanAuthTables.REFRESH_EXPIRES_AT;
import static io.framework.core.auth.human.HumanAuthTables.REFRESH_ID;
import static io.framework.core.auth.human.HumanAuthTables.REFRESH_REPLACED_BY_ID;
import static io.framework.core.auth.human.HumanAuthTables.REFRESH_SESSION_ID;
import static io.framework.core.auth.human.HumanAuthTables.REFRESH_STATUS;
import static io.framework.core.auth.human.HumanAuthTables.REFRESH_TOKEN;
import static io.framework.core.auth.human.HumanAuthTables.REFRESH_TOKEN_HASH;
import static io.framework.core.auth.human.HumanAuthTables.SESSION;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_EXPIRES_AT;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_ID;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_REVOKED_AT;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_STATUS;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_UPDATED_AT;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.val;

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
        Table<?> s = SESSION.as("s");
        var sId = field(name("s", "id"), UUID.class);
        var sStatus = field(name("s", "status"), String.class);
        var sExpiresAt = field(name("s", "expires_at"), OffsetDateTime.class);
        int inserted = dsl.insertInto(REFRESH_TOKEN)
            .columns(REFRESH_ID, REFRESH_SESSION_ID, REFRESH_TOKEN_HASH, REFRESH_EXPIRES_AT)
            .select(select(val(UUID.randomUUID()), sId, val(hash(raw)), sExpiresAt)
                .from(s)
                .where(sId.eq(sessionId)
                    .and(sStatus.eq(HumanSessionStatus.ACTIVE.code()))
                    .and(sExpiresAt.gt(currentOffsetDateTime()))))
            .execute();
        if (inserted != 1) throw unauthorized();
        return raw;
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public Rotation rotate(String presentedToken) {
        if (presentedToken == null || presentedToken.isBlank()) throw unauthorized();
        Record row = dsl.select(
                REFRESH_ID, REFRESH_SESSION_ID, REFRESH_STATUS, REFRESH_EXPIRES_AT,
                REFRESH_EXPIRES_AT.gt(currentOffsetDateTime()).as("not_expired"))
            .from(REFRESH_TOKEN)
            .where(REFRESH_TOKEN_HASH.eq(hash(presentedToken)))
            .forUpdate()
            .fetchOne();
        if (row == null) throw unauthorized();

        UUID tokenId = row.get(REFRESH_ID);
        UUID sessionId = row.get(REFRESH_SESSION_ID);
        String status = row.get(REFRESH_STATUS);
        if (HumanRefreshTokenStatus.ROTATED.matches(status)) {
            revokeFamily(sessionId);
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
        int updated = dsl.update(REFRESH_TOKEN)
            .set(REFRESH_STATUS, HumanRefreshTokenStatus.ROTATED.code())
            .set(REFRESH_CONSUMED_AT, currentOffsetDateTime())
            .set(REFRESH_REPLACED_BY_ID, replacementId)
            .where(REFRESH_ID.eq(tokenId)
                .and(REFRESH_STATUS.eq(HumanRefreshTokenStatus.ACTIVE.code())))
            .execute();
        if (updated != 1) {
            revokeFamily(sessionId);
            throw unauthorized();
        }

        Table<?> s = SESSION.as("s");
        var sId = field(name("s", "id"), UUID.class);
        var sStatus = field(name("s", "status"), String.class);
        var sExpiresAt = field(name("s", "expires_at"), OffsetDateTime.class);
        int inserted = dsl.insertInto(REFRESH_TOKEN)
            .columns(REFRESH_ID, REFRESH_SESSION_ID, REFRESH_TOKEN_HASH, REFRESH_EXPIRES_AT)
            .select(select(val(replacementId), sId, val(hash(replacement)), sExpiresAt)
                .from(s)
                .where(sId.eq(sessionId)
                    .and(sStatus.eq(HumanSessionStatus.ACTIVE.code()))
                    .and(sExpiresAt.gt(currentOffsetDateTime()))))
            .execute();
        if (inserted != 1) throw unauthorized();
        return new Rotation(sessionId, principal, replacement);
    }

    @Transactional
    public void revokePresentedToken(String presentedToken) {
        if (presentedToken == null || presentedToken.isBlank()) return;
        Record row = dsl.select(REFRESH_SESSION_ID)
            .from(REFRESH_TOKEN)
            .where(REFRESH_TOKEN_HASH.eq(hash(presentedToken)))
            .fetchOne();
        if (row != null) revokeFamily(row.get(REFRESH_SESSION_ID));
    }

    @Transactional
    public void revokeFamily(UUID sessionId) {
        dsl.update(SESSION)
            .set(SESSION_STATUS, HumanSessionStatus.REVOKED.code())
            .set(SESSION_REVOKED_AT, currentOffsetDateTime())
            .set(SESSION_UPDATED_AT, currentOffsetDateTime())
            .where(SESSION_ID.eq(sessionId)
                .and(SESSION_STATUS.eq(HumanSessionStatus.ACTIVE.code())))
            .execute();
        dsl.update(REFRESH_TOKEN)
            .set(REFRESH_STATUS, HumanRefreshTokenStatus.REVOKED.code())
            .where(REFRESH_SESSION_ID.eq(sessionId)
                .and(REFRESH_STATUS.eq(HumanRefreshTokenStatus.ACTIVE.code())))
            .execute();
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
