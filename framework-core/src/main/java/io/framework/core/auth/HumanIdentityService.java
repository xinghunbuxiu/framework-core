package io.framework.core.auth;

import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.jooq.DSLContext;
import org.jooq.exception.IntegrityConstraintViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;

@Service
public class HumanIdentityService {
    private static final int MAX_FAILED_ATTEMPTS = 10;
    private static final int LOCK_MINUTES = 15;

    private final DSLContext dsl;
    private final NodeService nodes;
    private final PasswordHashing passwords;
    private final Clock clock;

    public HumanIdentityService(DSLContext dsl, NodeService nodes,
                                PasswordHashing passwords, Clock clock) {
        this.dsl = dsl;
        this.nodes = nodes;
        this.passwords = passwords;
        this.clock = clock;
    }

    @Transactional
    public HumanCredentialDtos.CreatedIdentity create(String displayName, String identifier, String password) {
        validateInput(displayName, identifier, password);
        String normalized = normalize(identifier);
        UUID identityId = nodes.create(new NodeDtos.CreateRequest(
            PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID,
            displayName.trim(), "Framework human identity")).id();
        int activated = dsl.execute("""
            UPDATE fw_node SET status='ACTIVE',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND type_id=? AND status='PENDING'
            """, identityId, PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        if (activated != 1) throw new IllegalStateException("Could not activate HUMAN Identity");

        UUID credentialId = UUID.randomUUID();
        try {
            dsl.execute("""
                INSERT INTO fw_auth_human_credential
                  (id,human_identity_node_id,credential_type,identifier,normalized_identifier,password_hash)
                VALUES (?,?,'PASSWORD',?,?,?)
                """, credentialId, identityId, identifier.trim(), normalized, passwords.hash(password));
        } catch (IntegrityConstraintViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "A credential with this identifier already exists");
        }
        return new HumanCredentialDtos.CreatedIdentity(identityId, credentialId, "PASSWORD", identifier.trim());
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public HumanCredentialDtos.HumanPrincipal authenticatePassword(String identifier, String password) {
        if (identifier == null || password == null || identifier.isBlank() || password.isBlank()) {
            throw unauthorized();
        }
        Record row = dsl.fetchOne("""
            SELECT c.id,c.human_identity_node_id,c.password_hash,c.status,c.revision,
                   c.failed_attempts,c.locked_until,n.status AS identity_status,n.revision AS identity_revision
            FROM fw_auth_human_credential c
            JOIN fw_node n ON n.id=c.human_identity_node_id
            WHERE c.credential_type='PASSWORD' AND c.normalized_identifier=?
            FOR UPDATE OF c,n
            """, normalize(identifier));
        if (row == null) throw unauthorized();
        OffsetDateTime now = OffsetDateTime.now(clock);
        OffsetDateTime lockedUntil = row.get("locked_until", OffsetDateTime.class);
        if (!"ACTIVE".equals(row.get("status", String.class))
            || !"ACTIVE".equals(row.get("identity_status", String.class))
            || (lockedUntil != null && lockedUntil.isAfter(now))) {
            throw unauthorized();
        }

        if (!passwords.matches(password, row.get("password_hash", String.class))) {
            int attempts = row.get("failed_attempts", Integer.class) + 1;
            OffsetDateTime lock = attempts >= MAX_FAILED_ATTEMPTS
                ? now.plusMinutes(LOCK_MINUTES) : null;
            dsl.execute("""
                UPDATE fw_auth_human_credential
                SET failed_attempts=?,locked_until=?,updated_at=CURRENT_TIMESTAMP
                WHERE id=?
                """, attempts, lock, row.get("id", UUID.class));
            throw unauthorized();
        }

        dsl.execute("""
            UPDATE fw_auth_human_credential
            SET failed_attempts=0,locked_until=NULL,last_authenticated_at=CURRENT_TIMESTAMP,
                updated_at=CURRENT_TIMESTAMP
            WHERE id=?
            """, row.get("id", UUID.class));
        return new HumanCredentialDtos.HumanPrincipal(
            row.get("human_identity_node_id", UUID.class),
            row.get("id", UUID.class), row.get("revision", Long.class),
            row.get("identity_revision", Long.class));
    }

    @Transactional
    public HumanCredentialDtos.CredentialView suspend(UUID credentialId, long expectedRevision) {
        return transition(credentialId, expectedRevision, "SUSPENDED");
    }

    @Transactional
    public HumanCredentialDtos.CredentialView revoke(UUID credentialId, long expectedRevision) {
        return transition(credentialId, expectedRevision, "REVOKED");
    }

    @Transactional(readOnly = true)
    public HumanCredentialDtos.CredentialView get(UUID credentialId) {
        Record row = dsl.fetchOne("""
            SELECT id,human_identity_node_id,credential_type,identifier,status,revision,
                   failed_attempts,locked_until,last_authenticated_at,created_at,updated_at
            FROM fw_auth_human_credential WHERE id=?
            """, credentialId);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Human credential not found");
        return view(row);
    }

    private HumanCredentialDtos.CredentialView transition(UUID id, long expectedRevision, String status) {
        int changed = dsl.execute("""
            UPDATE fw_auth_human_credential
            SET status=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND revision=? AND status='ACTIVE'
            """, status, id, expectedRevision);
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT,
            "Human credential state or revision conflict");
        return get(id);
    }

    private HumanCredentialDtos.CredentialView view(Record row) {
        return new HumanCredentialDtos.CredentialView(
            row.get("id", UUID.class), row.get("human_identity_node_id", UUID.class),
            row.get("credential_type", String.class), row.get("identifier", String.class),
            row.get("status", String.class), row.get("revision", Long.class),
            row.get("failed_attempts", Integer.class), row.get("locked_until", OffsetDateTime.class),
            row.get("last_authenticated_at", OffsetDateTime.class),
            row.get("created_at", OffsetDateTime.class), row.get("updated_at", OffsetDateTime.class));
    }

    private void validateInput(String name, String identifier, String password) {
        if (name == null || name.isBlank() || name.length() > 200
            || identifier == null || identifier.isBlank() || identifier.length() > 254
            || password == null || password.length() < 10 || password.length() > 256) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Display name, identifier, or password does not meet requirements");
        }
    }

    private String normalize(String identifier) {
        return identifier.trim().toLowerCase(Locale.ROOT);
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid human credentials");
    }
}
