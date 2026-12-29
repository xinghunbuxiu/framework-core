package io.framework.auth.internal.human;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_CREDENTIAL;
import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static io.framework.auth.internal.persistence.IdentityStateTable.FW_NODE;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.node.NodeStatus;
import io.framework.api.security.CorrelationContext;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class HumanSessionService {

    static final int SESSION_TTL_DAYS = 30;

    private final DSLContext dsl;

    private final Clock clock;

    private final HumanSessionAuditRepository audit;

    public HumanSessionService(DSLContext dsl, Clock clock, HumanSessionAuditRepository audit) {
        this.dsl = dsl;
        this.clock = clock;
        this.audit = audit;
    }

    @Transactional
    public UUID create(io.framework.api.auth.HumanPrincipal principal) {
        if (principal == null) throw unauthorized();
        OffsetDateTime now = OffsetDateTime.now(clock);
        var c = FW_AUTH_HUMAN_CREDENTIAL.as("c");
        var n = FW_NODE.as("n");
        Record current =
                dsl.select(c.STATUS, c.REVISION, c.LOCKED_UNTIL, n.status, n.revision)
                        .from(c)
                        .join(n)
                        .on(n.id.eq(c.HUMAN_IDENTITY_NODE_ID))
                        .where(
                                c.ID.eq(principal.credentialId())
                                        .and(
                                                c.HUMAN_IDENTITY_NODE_ID.eq(
                                                        principal.humanIdentityNodeId())))
                        .forUpdate()
                        .of(c, n)
                        .fetchOne();
        OffsetDateTime lockedUntil = current == null ? null : current.get(c.LOCKED_UNTIL);
        if (current == null
                || !HumanCredentialStatus.ACTIVE.matches(current.get(c.STATUS))
                || !NodeStatus.ACTIVE.code().equals(current.get(n.status))
                || current.get(c.REVISION) != principal.credentialRevision()
                || current.get(n.revision) != principal.identityRevision()
                || (lockedUntil != null && lockedUntil.isAfter(now))) {
            throw unauthorized();
        }
        UUID id = UUID.randomUUID();
        OffsetDateTime expiresAt = now.plusDays(SESSION_TTL_DAYS);
        dsl.insertInto(FW_AUTH_HUMAN_SESSION)
                .columns(
                        FW_AUTH_HUMAN_SESSION.ID,
                        FW_AUTH_HUMAN_SESSION.HUMAN_IDENTITY_NODE_ID,
                        FW_AUTH_HUMAN_SESSION.HUMAN_CREDENTIAL_ID,
                        FW_AUTH_HUMAN_SESSION.IDENTITY_REVISION,
                        FW_AUTH_HUMAN_SESSION.CREDENTIAL_REVISION,
                        FW_AUTH_HUMAN_SESSION.EXPIRES_AT)
                .values(
                        id,
                        principal.humanIdentityNodeId(),
                        principal.credentialId(),
                        principal.identityRevision(),
                        principal.credentialRevision(),
                        expiresAt)
                .execute();
        audit.appendCreated(
                id,
                principal.humanIdentityNodeId(),
                principal.credentialId(),
                CorrelationContext.current());
        return id;
    }

    /**
     * Housekeeping: ACTIVE sessions past {@code expires_at} → EXPIRED + audit (ADR-0169). Does not
     * cascade refresh/OAuth — caller ({@code AuthNaturalExpiryService}) owns that.
     */
    @Transactional
    public List<ExpiredSession> expireDue() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        var due =
                dsl.select(
                                FW_AUTH_HUMAN_SESSION.ID,
                                FW_AUTH_HUMAN_SESSION.HUMAN_IDENTITY_NODE_ID,
                                FW_AUTH_HUMAN_SESSION.HUMAN_CREDENTIAL_ID)
                        .from(FW_AUTH_HUMAN_SESSION)
                        .where(
                                FW_AUTH_HUMAN_SESSION
                                        .STATUS
                                        .eq(HumanSessionStatus.ACTIVE.code())
                                        .and(FW_AUTH_HUMAN_SESSION.EXPIRES_AT.le(now)))
                        .orderBy(FW_AUTH_HUMAN_SESSION.ID)
                        .forUpdate()
                        .fetch();
        ArrayList<ExpiredSession> expired = new ArrayList<>();
        for (Record row : due) {
            UUID id = row.get(FW_AUTH_HUMAN_SESSION.ID);
            int changed =
                    dsl.update(FW_AUTH_HUMAN_SESSION)
                            .set(FW_AUTH_HUMAN_SESSION.STATUS, HumanSessionStatus.EXPIRED.code())
                            .set(FW_AUTH_HUMAN_SESSION.UPDATED_AT, currentOffsetDateTime())
                            .where(
                                    FW_AUTH_HUMAN_SESSION
                                            .ID
                                            .eq(id)
                                            .and(
                                                    FW_AUTH_HUMAN_SESSION.STATUS.eq(
                                                            HumanSessionStatus.ACTIVE.code())))
                            .execute();
            if (changed != 1) continue;
            UUID humanNodeId = row.get(FW_AUTH_HUMAN_SESSION.HUMAN_IDENTITY_NODE_ID);
            UUID credentialId = row.get(FW_AUTH_HUMAN_SESSION.HUMAN_CREDENTIAL_ID);
            audit.appendSystemExpired(id, humanNodeId, credentialId, CorrelationContext.current());
            expired.add(new ExpiredSession(id, humanNodeId, credentialId));
        }
        return expired;
    }

    public record ExpiredSession(UUID sessionId, UUID humanNodeId, UUID credentialId) {}

    @Transactional(readOnly = true, noRollbackFor = ResponseStatusException.class)
    public io.framework.api.auth.HumanPrincipal validate(UUID sessionId) {
        var s = FW_AUTH_HUMAN_SESSION.as("s");
        var c = FW_AUTH_HUMAN_CREDENTIAL.as("c");
        var n = FW_NODE.as("n");
        Record row =
                dsl.select(
                                s.HUMAN_IDENTITY_NODE_ID,
                                s.HUMAN_CREDENTIAL_ID,
                                s.IDENTITY_REVISION,
                                s.CREDENTIAL_REVISION,
                                c.REVISION,
                                c.STATUS,
                                n.revision,
                                n.status)
                        .from(s)
                        .join(c)
                        .on(c.ID.eq(s.HUMAN_CREDENTIAL_ID))
                        .join(n)
                        .on(n.id.eq(s.HUMAN_IDENTITY_NODE_ID))
                        .where(
                                s.ID.eq(sessionId)
                                        .and(s.STATUS.eq(HumanSessionStatus.ACTIVE.code()))
                                        .and(s.EXPIRES_AT.gt(currentOffsetDateTime()))
                                        .and(c.HUMAN_IDENTITY_NODE_ID.eq(s.HUMAN_IDENTITY_NODE_ID)))
                        .fetchOne();
        if (row == null
                || !HumanCredentialStatus.ACTIVE.matches(row.get(c.STATUS))
                || !NodeStatus.ACTIVE.code().equals(row.get(n.status))
                || row.get(s.IDENTITY_REVISION).longValue() != row.get(n.revision).longValue()
                || row.get(s.CREDENTIAL_REVISION).longValue() != row.get(c.REVISION).longValue()) {
            throw unauthorized();
        }
        return new io.framework.api.auth.HumanPrincipal(
                row.get(s.HUMAN_IDENTITY_NODE_ID),
                row.get(s.HUMAN_CREDENTIAL_ID),
                row.get(c.REVISION),
                row.get(n.revision));
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "Invalid or expired HUMAN session");
    }
}
