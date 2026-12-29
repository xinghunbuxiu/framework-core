package io.framework.auth.internal.oauth;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.security.AuthenticationEvents;
import io.framework.api.security.CorrelationContext;
import io.framework.auth.internal.jooq.Tables;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns grant expiry and revocation, preserving the session-before-grant lock order and
 * transactional audit evidence.
 */
@Service
public class OAuthGrantLifecycleService {

    private final DSLContext dsl;

    private final OAuthGrantAuditRepository grantAudit;

    private final OAuthRefreshTokenAuditRepository refreshTokenAudit;

    private final OAuthTokenEvents events;

    public OAuthGrantLifecycleService(
            DSLContext dsl,
            OAuthGrantAuditRepository grantAudit,
            OAuthRefreshTokenAuditRepository refreshTokenAudit,
            OAuthTokenEvents events) {
        this.dsl = dsl;
        this.grantAudit = grantAudit;
        this.refreshTokenAudit = refreshTokenAudit;
        this.events = events;
    }

    /**
     * ACTIVE grants past {@code expires_at} → EXPIRED + audit (ADR-0169). {@code revoked_at} stays
     * null.
     */
    @Transactional
    public int expireDueGrants() {
        var due =
                dsl.select(
                                Tables.FW_AUTH_OAUTH_GRANT.ID,
                                Tables.FW_AUTH_OAUTH_GRANT.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_NODE_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID)
                        .from(Tables.FW_AUTH_OAUTH_GRANT)
                        .where(
                                Tables.FW_AUTH_OAUTH_GRANT
                                        .STATUS
                                        .eq(OAuthGrantStatus.ACTIVE.code())
                                        .and(
                                                Tables.FW_AUTH_OAUTH_GRANT.EXPIRES_AT.le(
                                                        currentOffsetDateTime())))
                        .orderBy(Tables.FW_AUTH_OAUTH_GRANT.ID)
                        .forUpdate()
                        .fetch();
        return expireGrantRows(due);
    }

    /**
     * ACTIVE grants bound to a HUMAN session → EXPIRED (session natural-expiry cascade, ADR-0169).
     */
    @Transactional
    public int expireGrantsBoundToHumanSession(UUID humanSessionId) {
        if (humanSessionId == null) return 0;
        var activeGrants =
                dsl.select(
                                Tables.FW_AUTH_OAUTH_GRANT.ID,
                                Tables.FW_AUTH_OAUTH_GRANT.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_NODE_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID)
                        .from(Tables.FW_AUTH_OAUTH_GRANT)
                        .where(
                                Tables.FW_AUTH_OAUTH_GRANT
                                        .HUMAN_SESSION_ID
                                        .eq(humanSessionId)
                                        .and(
                                                Tables.FW_AUTH_OAUTH_GRANT.STATUS.eq(
                                                        OAuthGrantStatus.ACTIVE.code())))
                        .orderBy(Tables.FW_AUTH_OAUTH_GRANT.ID)
                        .forUpdate()
                        .fetch();
        int grants = expireGrantRows(activeGrants);
        dsl.update(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN)
                .set(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN
                                .HUMAN_SESSION_ID
                                .eq(humanSessionId)
                                .and(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT.isNull()))
                .execute();
        dsl.update(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
                .set(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_AUTH_OAUTH_REFRESH_TOKEN
                                .HUMAN_SESSION_ID
                                .eq(humanSessionId)
                                .and(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT.isNull()))
                .execute();
        return grants;
    }

    private int expireGrantRows(org.jooq.Result<? extends Record> grants) {
        int expired = 0;
        for (Record grant : grants) {
            int changed =
                    dsl.update(Tables.FW_AUTH_OAUTH_GRANT)
                            .set(Tables.FW_AUTH_OAUTH_GRANT.STATUS, OAuthGrantStatus.EXPIRED.code())
                            .where(
                                    Tables.FW_AUTH_OAUTH_GRANT
                                            .ID
                                            .eq(grant.get(Tables.FW_AUTH_OAUTH_GRANT.ID))
                                            .and(
                                                    Tables.FW_AUTH_OAUTH_GRANT.STATUS.eq(
                                                            OAuthGrantStatus.ACTIVE.code())))
                            .execute();
            if (changed != 1) continue;
            grantAudit.appendSystemExpired(
                    grant.get(Tables.FW_AUTH_OAUTH_GRANT.ID),
                    grant.get(Tables.FW_AUTH_OAUTH_GRANT.CLIENT_ID),
                    grant.get(Tables.FW_AUTH_OAUTH_GRANT.HUMAN_NODE_ID),
                    grant.get(Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID),
                    CorrelationContext.current());
            expired++;
        }
        return expired;
    }

    /**
     * Hard-revokes every OAuth grant and credential bound to a HUMAN browser session. Used when the
     * HUMAN session family is torn down (logout, refresh reuse, explicit revoke).
     */
    @Transactional
    public int revokeGrantsBoundToHumanSession(UUID humanSessionId) {
        if (humanSessionId == null) return 0;
        Record lockedSession =
                dsl.select(FW_AUTH_HUMAN_SESSION.ID)
                        .from(FW_AUTH_HUMAN_SESSION)
                        .where(FW_AUTH_HUMAN_SESSION.ID.eq(humanSessionId))
                        .forUpdate()
                        .fetchOne();
        if (lockedSession == null) return 0;
        var activeGrants =
                dsl.select(
                                Tables.FW_AUTH_OAUTH_GRANT.ID,
                                Tables.FW_AUTH_OAUTH_GRANT.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_NODE_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID)
                        .from(Tables.FW_AUTH_OAUTH_GRANT)
                        .where(
                                Tables.FW_AUTH_OAUTH_GRANT
                                        .HUMAN_SESSION_ID
                                        .eq(humanSessionId)
                                        .and(
                                                Tables.FW_AUTH_OAUTH_GRANT.STATUS.eq(
                                                        OAuthGrantStatus.ACTIVE.code())))
                        .orderBy(Tables.FW_AUTH_OAUTH_GRANT.ID)
                        .forUpdate()
                        .fetch();
        int grants = 0;
        for (Record grant : activeGrants) {
            int changed =
                    dsl.update(Tables.FW_AUTH_OAUTH_GRANT)
                            .set(Tables.FW_AUTH_OAUTH_GRANT.STATUS, OAuthGrantStatus.REVOKED.code())
                            .set(Tables.FW_AUTH_OAUTH_GRANT.REVOKED_AT, currentOffsetDateTime())
                            .where(
                                    Tables.FW_AUTH_OAUTH_GRANT
                                            .ID
                                            .eq(grant.get(Tables.FW_AUTH_OAUTH_GRANT.ID))
                                            .and(
                                                    Tables.FW_AUTH_OAUTH_GRANT.STATUS.eq(
                                                            OAuthGrantStatus.ACTIVE.code())))
                            .execute();
            if (changed == 1) {
                grantAudit.appendSessionRevoked(
                        grant.get(Tables.FW_AUTH_OAUTH_GRANT.ID),
                        grant.get(Tables.FW_AUTH_OAUTH_GRANT.CLIENT_ID),
                        grant.get(Tables.FW_AUTH_OAUTH_GRANT.HUMAN_NODE_ID),
                        grant.get(Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID),
                        CorrelationContext.current());
                grants++;
            }
        }
        dsl.update(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN)
                .set(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN
                                .HUMAN_SESSION_ID
                                .eq(humanSessionId)
                                .and(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT.isNull()))
                .execute();
        dsl.update(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
                .set(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_AUTH_OAUTH_REFRESH_TOKEN
                                .HUMAN_SESSION_ID
                                .eq(humanSessionId)
                                .and(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT.isNull()))
                .execute();
        if (grants > 0) {
            events.emitAuth(
                    "OAUTH",
                    "GRANT_REVOKE_SESSION",
                    AuthenticationEvents.Outcome.SUCCEEDED,
                    "HUMAN_SESSION_TEARDOWN",
                    null,
                    null,
                    "Revoked " + grants + " OAuth grant(s) bound to HUMAN session");
        }
        return grants;
    }

    public void revokeGrantAndFamily(
            UUID grantId, UUID familyId, OAuthGrantAuditRepository.RefreshRevocationReason reason) {
        Record grant =
                dsl.select(
                                Tables.FW_AUTH_OAUTH_GRANT.ID,
                                Tables.FW_AUTH_OAUTH_GRANT.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_NODE_ID,
                                Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID)
                        .from(Tables.FW_AUTH_OAUTH_GRANT)
                        .where(Tables.FW_AUTH_OAUTH_GRANT.ID.eq(grantId))
                        .forUpdate()
                        .fetchOne();
        if (grant != null) {
            int changed =
                    dsl.update(Tables.FW_AUTH_OAUTH_GRANT)
                            .set(Tables.FW_AUTH_OAUTH_GRANT.STATUS, OAuthGrantStatus.REVOKED.code())
                            .set(Tables.FW_AUTH_OAUTH_GRANT.REVOKED_AT, currentOffsetDateTime())
                            .where(
                                    Tables.FW_AUTH_OAUTH_GRANT
                                            .ID
                                            .eq(grantId)
                                            .and(
                                                    Tables.FW_AUTH_OAUTH_GRANT.STATUS.eq(
                                                            OAuthGrantStatus.ACTIVE.code())))
                            .execute();
            if (changed == 1) {
                grantAudit.appendRefreshFamilyRevoked(
                        grant.get(Tables.FW_AUTH_OAUTH_GRANT.ID),
                        grant.get(Tables.FW_AUTH_OAUTH_GRANT.CLIENT_ID),
                        grant.get(Tables.FW_AUTH_OAUTH_GRANT.HUMAN_NODE_ID),
                        grant.get(Tables.FW_AUTH_OAUTH_GRANT.HUMAN_SESSION_ID),
                        reason,
                        CorrelationContext.current());
            }
        }
        dsl.update(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN)
                .set(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN
                                .GRANT_ID
                                .eq(grantId)
                                .and(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.REVOKED_AT.isNull()))
                .execute();
        dsl.update(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
                .set(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_AUTH_OAUTH_REFRESH_TOKEN
                                .FAMILY_ID
                                .eq(familyId)
                                .and(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.REVOKED_AT.isNull()))
                .execute();
    }
}
