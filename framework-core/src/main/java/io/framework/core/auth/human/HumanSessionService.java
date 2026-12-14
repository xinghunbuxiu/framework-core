package io.framework.core.auth.human;

import io.framework.core.node.NodeStatus;

import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_CREDENTIAL;
import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static io.framework.core.jooq.Tables.FW_NODE;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.currentOffsetDateTime;

@Service
public class HumanSessionService {
    static final int SESSION_TTL_DAYS = 30;

    private final DSLContext dsl;
    private final Clock clock;

    public HumanSessionService(DSLContext dsl, Clock clock) {
        this.dsl = dsl;
        this.clock = clock;
    }

    @Transactional
    public UUID create(HumanCredentialDtos.HumanPrincipal principal) {
        UUID id = UUID.randomUUID();
        OffsetDateTime expiresAt = OffsetDateTime.now(clock).plusDays(SESSION_TTL_DAYS);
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
        return id;
    }

    @Transactional(readOnly = true, noRollbackFor = ResponseStatusException.class)
    public HumanCredentialDtos.HumanPrincipal validate(UUID sessionId) {
        var s = FW_AUTH_HUMAN_SESSION.as("s");
        var c = FW_AUTH_HUMAN_CREDENTIAL.as("c");
        var n = FW_NODE.as("n");

        Record row = dsl.select(
                s.HUMAN_IDENTITY_NODE_ID, s.HUMAN_CREDENTIAL_ID, s.IDENTITY_REVISION, s.CREDENTIAL_REVISION,
                c.REVISION.as("current_credential_revision"),
                c.STATUS.as("credential_status"),
                n.REVISION.as("current_identity_revision"),
                n.STATUS.as("identity_status"))
            .from(s)
            .join(c).on(c.ID.eq(s.HUMAN_CREDENTIAL_ID))
            .join(n).on(n.ID.eq(s.HUMAN_IDENTITY_NODE_ID))
            .where(s.ID.eq(sessionId)
                .and(s.STATUS.eq(HumanSessionStatus.ACTIVE.code()))
                .and(s.EXPIRES_AT.gt(currentOffsetDateTime()))
                .and(c.HUMAN_IDENTITY_NODE_ID.eq(s.HUMAN_IDENTITY_NODE_ID)))
            .fetchOne();
        if (row == null
            || !HumanCredentialStatus.ACTIVE.matches(row.get("credential_status", String.class))
            || !NodeStatus.ACTIVE.code().equals(row.get("identity_status", String.class))
            || row.get(s.IDENTITY_REVISION).longValue()
                != row.get("current_identity_revision", Long.class).longValue()
            || row.get(s.CREDENTIAL_REVISION).longValue()
                != row.get("current_credential_revision", Long.class).longValue()) {
            throw unauthorized();
        }
        return new HumanCredentialDtos.HumanPrincipal(
            row.get(s.HUMAN_IDENTITY_NODE_ID),
            row.get(s.HUMAN_CREDENTIAL_ID),
            row.get("current_credential_revision", Long.class),
            row.get("current_identity_revision", Long.class));
    }

    @Transactional
    public void revoke(UUID sessionId) {
        dsl.update(FW_AUTH_HUMAN_SESSION)
            .set(FW_AUTH_HUMAN_SESSION.STATUS, HumanSessionStatus.REVOKED.code())
            .set(FW_AUTH_HUMAN_SESSION.REVOKED_AT, currentOffsetDateTime())
            .set(FW_AUTH_HUMAN_SESSION.UPDATED_AT, currentOffsetDateTime())
            .where(FW_AUTH_HUMAN_SESSION.ID.eq(sessionId)
                .and(FW_AUTH_HUMAN_SESSION.STATUS.eq(HumanSessionStatus.ACTIVE.code())))
            .execute();
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired HUMAN session");
    }
}
