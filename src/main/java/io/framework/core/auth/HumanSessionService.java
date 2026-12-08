package io.framework.core.auth;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.UUID;

@Service
public class HumanSessionService {
    private static final int SESSION_TTL_DAYS = 30;
    private final DSLContext dsl;

    public HumanSessionService(DSLContext dsl) { this.dsl = dsl; }

    @Transactional
    public UUID create(HumanCredentialDtos.HumanPrincipal principal) {
        UUID id = UUID.randomUUID();
        dsl.execute("""
            INSERT INTO fw_auth_human_session
              (id,human_identity_node_id,human_credential_id,identity_revision,credential_revision,expires_at)
            VALUES (?,?,?,?,?,?)
            """, id, principal.humanIdentityNodeId(), principal.credentialId(),
            principal.identityRevision(), principal.credentialRevision(),
            OffsetDateTime.now().plusDays(SESSION_TTL_DAYS));
        return id;
    }

    @Transactional(readOnly = true)
    public HumanCredentialDtos.HumanPrincipal validate(UUID sessionId) {
        Record row = dsl.fetchOne("""
            SELECT s.human_identity_node_id,s.human_credential_id,
                   s.identity_revision,s.credential_revision,
                   c.revision AS current_credential_revision,
                   c.status AS credential_status,
                   n.revision AS current_identity_revision,
                   n.status AS identity_status
            FROM fw_auth_human_session s
            JOIN fw_auth_human_credential c ON c.id=s.human_credential_id
            JOIN fw_node n ON n.id=s.human_identity_node_id
            WHERE s.id=? AND s.status='ACTIVE'
              AND s.expires_at>CURRENT_TIMESTAMP
              AND c.human_identity_node_id=s.human_identity_node_id
            """, sessionId);
        if (row == null
            || !"ACTIVE".equals(row.get("credential_status", String.class))
            || !"ACTIVE".equals(row.get("identity_status", String.class))
            || row.get("identity_revision", Long.class).longValue()
                != row.get("current_identity_revision", Long.class).longValue()
            || row.get("credential_revision", Long.class).longValue()
                != row.get("current_credential_revision", Long.class).longValue()) {
            throw unauthorized();
        }
        return new HumanCredentialDtos.HumanPrincipal(
            row.get("human_identity_node_id", UUID.class),
            row.get("human_credential_id", UUID.class),
            row.get("current_credential_revision", Long.class),
            row.get("current_identity_revision", Long.class));
    }

    @Transactional
    public void revoke(UUID sessionId) {
        dsl.execute("""
            UPDATE fw_auth_human_session
            SET status='REVOKED',revoked_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND status='ACTIVE'
            """, sessionId);
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired HUMAN session");
    }
}
