package io.framework.core.auth.human;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Table;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL;
import static io.framework.core.auth.human.HumanAuthTables.IDENTITY_NODE_ACTIVE;
import static io.framework.core.auth.human.HumanAuthTables.NODE;
import static io.framework.core.auth.human.HumanAuthTables.SESSION;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_CREDENTIAL_ID;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_CREDENTIAL_REVISION;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_EXPIRES_AT;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_ID;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_IDENTITY_NODE_ID;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_IDENTITY_REVISION;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_REVOKED_AT;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_STATUS;
import static io.framework.core.auth.human.HumanAuthTables.SESSION_UPDATED_AT;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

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
        dsl.insertInto(SESSION)
            .columns(
                SESSION_ID,
                SESSION_IDENTITY_NODE_ID,
                SESSION_CREDENTIAL_ID,
                SESSION_IDENTITY_REVISION,
                SESSION_CREDENTIAL_REVISION,
                SESSION_EXPIRES_AT)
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
        Table<?> s = SESSION.as("s");
        Table<?> c = CREDENTIAL.as("c");
        Table<?> n = NODE.as("n");

        var sIdentityNodeId = field(name("s", "human_identity_node_id"), UUID.class);
        var sCredentialId = field(name("s", "human_credential_id"), UUID.class);
        var sIdentityRevision = field(name("s", "identity_revision"), Long.class);
        var sCredentialRevision = field(name("s", "credential_revision"), Long.class);
        var sStatus = field(name("s", "status"), String.class);
        var sExpiresAt = field(name("s", "expires_at"), OffsetDateTime.class);
        var cRevision = field(name("c", "revision"), Long.class);
        var cStatus = field(name("c", "status"), String.class);
        var cIdentityNodeId = field(name("c", "human_identity_node_id"), UUID.class);
        var nRevision = field(name("n", "revision"), Long.class);
        var nStatus = field(name("n", "status"), String.class);

        Record row = dsl.select(
                sIdentityNodeId, sCredentialId, sIdentityRevision, sCredentialRevision,
                cRevision.as("current_credential_revision"),
                cStatus.as("credential_status"),
                nRevision.as("current_identity_revision"),
                nStatus.as("identity_status"))
            .from(s)
            .join(c).on(field(name("c", "id"), UUID.class).eq(sCredentialId))
            .join(n).on(field(name("n", "id"), UUID.class).eq(sIdentityNodeId))
            .where(field(name("s", "id"), UUID.class).eq(sessionId)
                .and(sStatus.eq(HumanSessionStatus.ACTIVE.code()))
                .and(sExpiresAt.gt(currentOffsetDateTime()))
                .and(cIdentityNodeId.eq(sIdentityNodeId)))
            .fetchOne();
        if (row == null
            || !HumanCredentialStatus.ACTIVE.matches(row.get("credential_status", String.class))
            || !IDENTITY_NODE_ACTIVE.equals(row.get("identity_status", String.class))
            || row.get(sIdentityRevision).longValue()
                != row.get("current_identity_revision", Long.class).longValue()
            || row.get(sCredentialRevision).longValue()
                != row.get("current_credential_revision", Long.class).longValue()) {
            throw unauthorized();
        }
        return new HumanCredentialDtos.HumanPrincipal(
            row.get(sIdentityNodeId),
            row.get(sCredentialId),
            row.get("current_credential_revision", Long.class),
            row.get("current_identity_revision", Long.class));
    }

    @Transactional
    public void revoke(UUID sessionId) {
        dsl.update(SESSION)
            .set(SESSION_STATUS, HumanSessionStatus.REVOKED.code())
            .set(SESSION_REVOKED_AT, currentOffsetDateTime())
            .set(SESSION_UPDATED_AT, currentOffsetDateTime())
            .where(SESSION_ID.eq(sessionId)
                .and(SESSION_STATUS.eq(HumanSessionStatus.ACTIVE.code())))
            .execute();
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired HUMAN session");
    }
}
