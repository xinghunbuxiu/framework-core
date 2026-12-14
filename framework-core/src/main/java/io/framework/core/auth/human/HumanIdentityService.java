package io.framework.core.auth.human;

import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Table;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;

import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_CREATED_AT;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_FAILED_ATTEMPTS;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_ID;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_IDENTIFIER;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_IDENTITY_NODE_ID;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_LAST_AUTHENTICATED_AT;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_LOCKED_UNTIL;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_NORMALIZED_IDENTIFIER;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_PASSWORD_HASH;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_REVISION;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_STATUS;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_TYPE;
import static io.framework.core.auth.human.HumanAuthTables.CREDENTIAL_UPDATED_AT;
import static io.framework.core.auth.human.HumanAuthTables.IDENTITY_NODE_ACTIVE;
import static io.framework.core.auth.human.HumanAuthTables.NODE;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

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
        NodeDtos.NodeView pendingIdentity = nodes.create(new NodeDtos.CreateRequest(
            PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID,
            displayName.trim(), "Framework human identity"));
        UUID identityId = nodes.activatePending(pendingIdentity.id(), pendingIdentity.revision()).id();

        UUID credentialId = UUID.randomUUID();
        try {
            dsl.insertInto(CREDENTIAL)
                .columns(
                    CREDENTIAL_ID,
                    CREDENTIAL_IDENTITY_NODE_ID,
                    CREDENTIAL_TYPE,
                    CREDENTIAL_IDENTIFIER,
                    CREDENTIAL_NORMALIZED_IDENTIFIER,
                    CREDENTIAL_PASSWORD_HASH)
                .values(
                    credentialId,
                    identityId,
                    HumanCredentialType.PASSWORD.code(),
                    identifier.trim(),
                    normalized,
                    passwords.hash(password))
                .execute();
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "A credential with this identifier already exists");
        }
        return new HumanCredentialDtos.CreatedIdentity(
            identityId, credentialId, HumanCredentialType.PASSWORD.code(), identifier.trim());
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public HumanCredentialDtos.HumanPrincipal authenticatePassword(String identifier, String password) {
        if (identifier == null || password == null || identifier.isBlank() || password.isBlank()) {
            throw unauthorized();
        }
        Table<?> c = CREDENTIAL.as("c");
        Table<?> n = NODE.as("n");
        var cId = field(name("c", "id"), UUID.class);
        var cIdentityNodeId = field(name("c", "human_identity_node_id"), UUID.class);
        var cPasswordHash = field(name("c", "password_hash"), String.class);
        var cStatus = field(name("c", "status"), String.class);
        var cRevision = field(name("c", "revision"), Long.class);
        var cFailedAttempts = field(name("c", "failed_attempts"), Integer.class);
        var cLockedUntil = field(name("c", "locked_until"), OffsetDateTime.class);
        var cCredentialType = field(name("c", "credential_type"), String.class);
        var cNormalizedIdentifier = field(name("c", "normalized_identifier"), String.class);
        var nStatus = field(name("n", "status"), String.class);
        var nRevision = field(name("n", "revision"), Long.class);

        Record row = dsl.select(
                cId, cIdentityNodeId, cPasswordHash, cStatus, cRevision, cFailedAttempts, cLockedUntil,
                nStatus.as("identity_status"), nRevision.as("identity_revision"))
            .from(c)
            .join(n).on(field(name("n", "id"), UUID.class).eq(cIdentityNodeId))
            .where(cCredentialType.eq(HumanCredentialType.PASSWORD.code())
                .and(cNormalizedIdentifier.eq(normalize(identifier))))
            .forUpdate().of(c, n)
            .fetchOne();
        if (row == null) throw unauthorized();

        OffsetDateTime now = OffsetDateTime.now(clock);
        OffsetDateTime lockedUntil = row.get(cLockedUntil);
        if (!HumanCredentialStatus.ACTIVE.matches(row.get(cStatus))
            || !IDENTITY_NODE_ACTIVE.equals(row.get("identity_status", String.class))
            || (lockedUntil != null && lockedUntil.isAfter(now))) {
            throw unauthorized();
        }

        if (!passwords.matches(password, row.get(cPasswordHash))) {
            int attempts = row.get(cFailedAttempts) + 1;
            OffsetDateTime lock = attempts >= MAX_FAILED_ATTEMPTS
                ? now.plusMinutes(LOCK_MINUTES) : null;
            dsl.update(CREDENTIAL)
                .set(CREDENTIAL_FAILED_ATTEMPTS, attempts)
                .set(CREDENTIAL_LOCKED_UNTIL, lock)
                .set(CREDENTIAL_UPDATED_AT, currentOffsetDateTime())
                .where(CREDENTIAL_ID.eq(row.get(cId)))
                .execute();
            throw unauthorized();
        }

        dsl.update(CREDENTIAL)
            .set(CREDENTIAL_FAILED_ATTEMPTS, 0)
            .setNull(CREDENTIAL_LOCKED_UNTIL)
            .set(CREDENTIAL_LAST_AUTHENTICATED_AT, currentOffsetDateTime())
            .set(CREDENTIAL_UPDATED_AT, currentOffsetDateTime())
            .where(CREDENTIAL_ID.eq(row.get(cId)))
            .execute();
        return new HumanCredentialDtos.HumanPrincipal(
            row.get(cIdentityNodeId),
            row.get(cId),
            row.get(cRevision),
            row.get("identity_revision", Long.class));
    }

    @Transactional
    public HumanCredentialDtos.CredentialView suspend(UUID credentialId, long expectedRevision) {
        return transition(credentialId, expectedRevision, HumanCredentialStatus.SUSPENDED);
    }

    @Transactional
    public HumanCredentialDtos.CredentialView revoke(UUID credentialId, long expectedRevision) {
        return transition(credentialId, expectedRevision, HumanCredentialStatus.REVOKED);
    }

    @Transactional(readOnly = true)
    public HumanCredentialDtos.CredentialView get(UUID credentialId) {
        Record row = dsl.select(
                CREDENTIAL_ID, CREDENTIAL_IDENTITY_NODE_ID, CREDENTIAL_TYPE, CREDENTIAL_IDENTIFIER,
                CREDENTIAL_STATUS, CREDENTIAL_REVISION, CREDENTIAL_FAILED_ATTEMPTS, CREDENTIAL_LOCKED_UNTIL,
                CREDENTIAL_LAST_AUTHENTICATED_AT, CREDENTIAL_CREATED_AT, CREDENTIAL_UPDATED_AT)
            .from(CREDENTIAL)
            .where(CREDENTIAL_ID.eq(credentialId))
            .fetchOne();
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Human credential not found");
        return view(row);
    }

    private HumanCredentialDtos.CredentialView transition(
        UUID id, long expectedRevision, HumanCredentialStatus status) {
        int changed = dsl.update(CREDENTIAL)
            .set(CREDENTIAL_STATUS, status.code())
            .set(CREDENTIAL_REVISION, CREDENTIAL_REVISION.plus(1))
            .set(CREDENTIAL_UPDATED_AT, currentOffsetDateTime())
            .where(CREDENTIAL_ID.eq(id)
                .and(CREDENTIAL_REVISION.eq(expectedRevision))
                .and(CREDENTIAL_STATUS.eq(HumanCredentialStatus.ACTIVE.code())))
            .execute();
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT,
            "Human credential state or revision conflict");
        return get(id);
    }

    private HumanCredentialDtos.CredentialView view(Record row) {
        return new HumanCredentialDtos.CredentialView(
            row.get(CREDENTIAL_ID), row.get(CREDENTIAL_IDENTITY_NODE_ID),
            row.get(CREDENTIAL_TYPE), row.get(CREDENTIAL_IDENTIFIER),
            row.get(CREDENTIAL_STATUS), row.get(CREDENTIAL_REVISION),
            row.get(CREDENTIAL_FAILED_ATTEMPTS), row.get(CREDENTIAL_LOCKED_UNTIL),
            row.get(CREDENTIAL_LAST_AUTHENTICATED_AT),
            row.get(CREDENTIAL_CREATED_AT), row.get(CREDENTIAL_UPDATED_AT));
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
