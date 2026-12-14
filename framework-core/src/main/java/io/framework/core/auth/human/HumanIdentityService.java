package io.framework.core.auth.human;

import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_CREDENTIAL;
import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static io.framework.core.jooq.Tables.FW_AUTH_HUMAN_REFRESH_TOKEN;
import static io.framework.core.jooq.Tables.FW_NODE;

import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.node.NodeStatus;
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
            dsl.insertInto(FW_AUTH_HUMAN_CREDENTIAL)
                .columns(
                    FW_AUTH_HUMAN_CREDENTIAL.ID,
                    FW_AUTH_HUMAN_CREDENTIAL.HUMAN_IDENTITY_NODE_ID,
                    FW_AUTH_HUMAN_CREDENTIAL.CREDENTIAL_TYPE,
                    FW_AUTH_HUMAN_CREDENTIAL.IDENTIFIER,
                    FW_AUTH_HUMAN_CREDENTIAL.NORMALIZED_IDENTIFIER,
                    FW_AUTH_HUMAN_CREDENTIAL.PASSWORD_HASH)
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
        Table<?> c = FW_AUTH_HUMAN_CREDENTIAL.as("c");
        Table<?> n = FW_NODE.as("n");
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
            || !NodeStatus.ACTIVE.code().equals(row.get("identity_status", String.class))
            || (lockedUntil != null && lockedUntil.isAfter(now))) {
            throw unauthorized();
        }

        if (!passwords.matches(password, row.get(cPasswordHash))) {
            int attempts = row.get(cFailedAttempts) + 1;
            OffsetDateTime lock = attempts >= MAX_FAILED_ATTEMPTS
                ? now.plusMinutes(LOCK_MINUTES) : null;
            dsl.update(FW_AUTH_HUMAN_CREDENTIAL)
                .set(FW_AUTH_HUMAN_CREDENTIAL.FAILED_ATTEMPTS, attempts)
                .set(FW_AUTH_HUMAN_CREDENTIAL.LOCKED_UNTIL, lock)
                .set(FW_AUTH_HUMAN_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
                .where(FW_AUTH_HUMAN_CREDENTIAL.ID.eq(row.get(cId)))
                .execute();
            throw unauthorized();
        }

        dsl.update(FW_AUTH_HUMAN_CREDENTIAL)
            .set(FW_AUTH_HUMAN_CREDENTIAL.FAILED_ATTEMPTS, 0)
            .setNull(FW_AUTH_HUMAN_CREDENTIAL.LOCKED_UNTIL)
            .set(FW_AUTH_HUMAN_CREDENTIAL.LAST_AUTHENTICATED_AT, currentOffsetDateTime())
            .set(FW_AUTH_HUMAN_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
            .where(FW_AUTH_HUMAN_CREDENTIAL.ID.eq(row.get(cId)))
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
                FW_AUTH_HUMAN_CREDENTIAL.ID, FW_AUTH_HUMAN_CREDENTIAL.HUMAN_IDENTITY_NODE_ID, FW_AUTH_HUMAN_CREDENTIAL.CREDENTIAL_TYPE, FW_AUTH_HUMAN_CREDENTIAL.IDENTIFIER,
                FW_AUTH_HUMAN_CREDENTIAL.STATUS, FW_AUTH_HUMAN_CREDENTIAL.REVISION, FW_AUTH_HUMAN_CREDENTIAL.FAILED_ATTEMPTS, FW_AUTH_HUMAN_CREDENTIAL.LOCKED_UNTIL,
                FW_AUTH_HUMAN_CREDENTIAL.LAST_AUTHENTICATED_AT, FW_AUTH_HUMAN_CREDENTIAL.CREATED_AT, FW_AUTH_HUMAN_CREDENTIAL.UPDATED_AT)
            .from(FW_AUTH_HUMAN_CREDENTIAL)
            .where(FW_AUTH_HUMAN_CREDENTIAL.ID.eq(credentialId))
            .fetchOne();
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Human credential not found");
        return view(row);
    }

    private HumanCredentialDtos.CredentialView transition(
        UUID id, long expectedRevision, HumanCredentialStatus status) {
        int changed = dsl.update(FW_AUTH_HUMAN_CREDENTIAL)
            .set(FW_AUTH_HUMAN_CREDENTIAL.STATUS, status.code())
            .set(FW_AUTH_HUMAN_CREDENTIAL.REVISION, FW_AUTH_HUMAN_CREDENTIAL.REVISION.plus(1))
            .set(FW_AUTH_HUMAN_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
            .where(FW_AUTH_HUMAN_CREDENTIAL.ID.eq(id)
                .and(FW_AUTH_HUMAN_CREDENTIAL.REVISION.eq(expectedRevision))
                .and(FW_AUTH_HUMAN_CREDENTIAL.STATUS.eq(HumanCredentialStatus.ACTIVE.code())))
            .execute();
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT,
            "Human credential state or revision conflict");
        return get(id);
    }

    private HumanCredentialDtos.CredentialView view(Record row) {
        return new HumanCredentialDtos.CredentialView(
            row.get(FW_AUTH_HUMAN_CREDENTIAL.ID), row.get(FW_AUTH_HUMAN_CREDENTIAL.HUMAN_IDENTITY_NODE_ID),
            row.get(FW_AUTH_HUMAN_CREDENTIAL.CREDENTIAL_TYPE), row.get(FW_AUTH_HUMAN_CREDENTIAL.IDENTIFIER),
            row.get(FW_AUTH_HUMAN_CREDENTIAL.STATUS), row.get(FW_AUTH_HUMAN_CREDENTIAL.REVISION),
            row.get(FW_AUTH_HUMAN_CREDENTIAL.FAILED_ATTEMPTS), row.get(FW_AUTH_HUMAN_CREDENTIAL.LOCKED_UNTIL),
            row.get(FW_AUTH_HUMAN_CREDENTIAL.LAST_AUTHENTICATED_AT),
            row.get(FW_AUTH_HUMAN_CREDENTIAL.CREATED_AT), row.get(FW_AUTH_HUMAN_CREDENTIAL.UPDATED_AT));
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
