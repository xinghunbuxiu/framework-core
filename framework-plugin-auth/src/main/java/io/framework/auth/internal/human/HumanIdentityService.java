package io.framework.auth.internal.human;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_CREDENTIAL;
import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static io.framework.auth.internal.persistence.IdentityStateTable.FW_NODE;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.node.NodeStatus;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.security.CorrelationContext;
import io.framework.api.security.IdentityProvisioning;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class HumanIdentityService {

    private static final int MAX_FAILED_ATTEMPTS = 10;

    private static final int LOCK_MINUTES = 15;

    private final DSLContext dsl;

    private final IdentityProvisioning nodes;

    private final PasswordHashing passwords;

    private final Clock clock;

    private final HumanCredentialAuditRepository credentialAudit;

    private final HumanRefreshTokenService refreshTokens;

    public HumanIdentityService(
            DSLContext dsl,
            IdentityProvisioning nodes,
            PasswordHashing passwords,
            Clock clock,
            HumanCredentialAuditRepository credentialAudit,
            HumanRefreshTokenService refreshTokens) {
        this.dsl = dsl;
        this.nodes = nodes;
        this.passwords = passwords;
        this.clock = clock;
        this.credentialAudit = credentialAudit;
        this.refreshTokens = refreshTokens;
    }

    @Transactional
    public HumanCredentialDtos.CreatedIdentity create(
            String displayName, String identifier, String password) {
        validateInput(displayName, identifier, password);
        String normalized = normalize(identifier);
        UUID identityId = nodes.createHumanIdentity(displayName.trim());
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
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "A credential with this identifier already exists");
        }
        credentialAudit.appendCreated(credentialId, identityId, CorrelationContext.current());
        return new HumanCredentialDtos.CreatedIdentity(
                identityId, credentialId, HumanCredentialType.PASSWORD.code(), identifier.trim());
    }

    /**
     * Changes the password of the authenticated HUMAN identity. The current password is required;
     * all sessions, refresh tokens and session-bound OAuth grants are revoked.
     */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void changePassword(
            AuthenticatedContext context, String currentPassword, String newPassword) {
        requirePasswordChangeInput(context, currentPassword, newPassword);
        UUID credentialId;
        UUID sessionId;
        try {
            credentialId =
                    UUID.fromString(String.valueOf(context.attributes().get("credentialId")));
            sessionId = UUID.fromString(String.valueOf(context.attributes().get("sessionId")));
        } catch (IllegalArgumentException exception) {
            throw unauthorized();
        }
        var c = FW_AUTH_HUMAN_CREDENTIAL.as("password_change_credential");
        var n = FW_NODE.as("password_change_identity");
        Record credential =
                dsl.select(
                                c.ID,
                                c.PASSWORD_HASH,
                                c.STATUS,
                                c.REVISION,
                                c.FAILED_ATTEMPTS,
                                c.LOCKED_UNTIL,
                                n.status,
                                n.revision)
                        .from(c)
                        .join(n)
                        .on(n.id.eq(c.HUMAN_IDENTITY_NODE_ID))
                        .where(
                                c.ID.eq(credentialId)
                                        .and(c.HUMAN_IDENTITY_NODE_ID.eq(context.humanNodeId())))
                        .forUpdate()
                        .of(c, n)
                        .fetchOne();
        OffsetDateTime now = OffsetDateTime.now(clock);
        OffsetDateTime lockedUntil = credential == null ? null : credential.get(c.LOCKED_UNTIL);
        if (credential == null
                || !HumanCredentialStatus.ACTIVE.matches(credential.get(c.STATUS))
                || !NodeStatus.ACTIVE.code().equals(credential.get(n.status))
                || (lockedUntil != null && lockedUntil.isAfter(now))) {
            throw unauthorized();
        }
        Record session =
                dsl.select(FW_AUTH_HUMAN_SESSION.ID)
                        .from(FW_AUTH_HUMAN_SESSION)
                        .where(
                                FW_AUTH_HUMAN_SESSION
                                        .ID
                                        .eq(sessionId)
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.HUMAN_IDENTITY_NODE_ID.eq(
                                                        context.humanNodeId()))
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.HUMAN_CREDENTIAL_ID.eq(
                                                        credentialId))
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.CREDENTIAL_REVISION.eq(
                                                        credential.get(c.REVISION)))
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.IDENTITY_REVISION.eq(
                                                        credential.get(n.revision)))
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.STATUS.eq(
                                                        HumanSessionStatus.ACTIVE.code()))
                                        .and(FW_AUTH_HUMAN_SESSION.EXPIRES_AT.gt(now)))
                        .forUpdate()
                        .fetchOne();
        if (session == null) throw unauthorized();
        int failedAttempts = credential.get(c.FAILED_ATTEMPTS);
        String storedHash = credential.get(c.PASSWORD_HASH);
        if (!passwords.matches(currentPassword, storedHash)) {
            int attempts = failedAttempts + 1;
            OffsetDateTime newLock =
                    attempts >= MAX_FAILED_ATTEMPTS ? now.plusMinutes(LOCK_MINUTES) : null;
            dsl.update(FW_AUTH_HUMAN_CREDENTIAL)
                    .set(FW_AUTH_HUMAN_CREDENTIAL.FAILED_ATTEMPTS, attempts)
                    .set(FW_AUTH_HUMAN_CREDENTIAL.LOCKED_UNTIL, newLock)
                    .set(FW_AUTH_HUMAN_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
                    .where(FW_AUTH_HUMAN_CREDENTIAL.ID.eq(credentialId))
                    .execute();
            if (newLock != null && (lockedUntil == null || !lockedUntil.isAfter(now))) {
                credentialAudit.appendLocked(
                        credentialId,
                        context.humanNodeId(),
                        credential.get(c.STATUS),
                        failedAttempts,
                        lockedUntil,
                        attempts,
                        newLock,
                        CorrelationContext.current());
            }
            throw unauthorized();
        }
        if (passwords.matches(newPassword, storedHash)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The new password must differ from the current password");
        }
        int updated =
                dsl.update(FW_AUTH_HUMAN_CREDENTIAL)
                        .set(FW_AUTH_HUMAN_CREDENTIAL.PASSWORD_HASH, passwords.hash(newPassword))
                        .set(
                                FW_AUTH_HUMAN_CREDENTIAL.REVISION,
                                FW_AUTH_HUMAN_CREDENTIAL.REVISION.plus(1))
                        .set(FW_AUTH_HUMAN_CREDENTIAL.FAILED_ATTEMPTS, 0)
                        .setNull(FW_AUTH_HUMAN_CREDENTIAL.LOCKED_UNTIL)
                        .set(FW_AUTH_HUMAN_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
                        .where(
                                FW_AUTH_HUMAN_CREDENTIAL
                                        .ID
                                        .eq(credentialId)
                                        .and(
                                                FW_AUTH_HUMAN_CREDENTIAL.REVISION.eq(
                                                        credential.get(c.REVISION))))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "HUMAN credential changed concurrently; retry the operation");
        credentialAudit.appendPasswordChanged(
                credentialId,
                context.humanNodeId(),
                failedAttempts,
                lockedUntil,
                CorrelationContext.current());
        refreshTokens.revokeAllForCredentialPasswordChange(credentialId);
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public io.framework.api.auth.HumanPrincipal authenticatePassword(
            String identifier, String password) {
        if (identifier == null || password == null || identifier.isBlank() || password.isBlank()) {
            throw unauthorized();
        }
        var c = FW_AUTH_HUMAN_CREDENTIAL.as("c");
        var n = FW_NODE.as("n");
        Record row =
                dsl.select(
                                c.ID,
                                c.HUMAN_IDENTITY_NODE_ID,
                                c.PASSWORD_HASH,
                                c.STATUS,
                                c.REVISION,
                                c.FAILED_ATTEMPTS,
                                c.LOCKED_UNTIL,
                                n.status,
                                n.revision)
                        .from(c)
                        .join(n)
                        .on(n.id.eq(c.HUMAN_IDENTITY_NODE_ID))
                        .where(
                                c.CREDENTIAL_TYPE
                                        .eq(HumanCredentialType.PASSWORD.code())
                                        .and(c.NORMALIZED_IDENTIFIER.eq(normalize(identifier))))
                        .forUpdate()
                        .of(c, n)
                        .fetchOne();
        if (row == null) throw unauthorized();
        OffsetDateTime now = OffsetDateTime.now(clock);
        OffsetDateTime lockedUntil = row.get(c.LOCKED_UNTIL);
        if (!HumanCredentialStatus.ACTIVE.matches(row.get(c.STATUS))
                || !NodeStatus.ACTIVE.code().equals(row.get(n.status))
                || (lockedUntil != null && lockedUntil.isAfter(now))) {
            throw unauthorized();
        }
        int beforeFailedAttempts = row.get(c.FAILED_ATTEMPTS);
        if (!passwords.matches(password, row.get(c.PASSWORD_HASH))) {
            int attempts = beforeFailedAttempts + 1;
            OffsetDateTime lock =
                    attempts >= MAX_FAILED_ATTEMPTS ? now.plusMinutes(LOCK_MINUTES) : null;
            dsl.update(FW_AUTH_HUMAN_CREDENTIAL)
                    .set(FW_AUTH_HUMAN_CREDENTIAL.FAILED_ATTEMPTS, attempts)
                    .set(FW_AUTH_HUMAN_CREDENTIAL.LOCKED_UNTIL, lock)
                    .set(FW_AUTH_HUMAN_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
                    .where(FW_AUTH_HUMAN_CREDENTIAL.ID.eq(row.get(c.ID)))
                    .execute();
            if (lock != null && (lockedUntil == null || !lockedUntil.isAfter(now))) {
                credentialAudit.appendLocked(
                        row.get(c.ID),
                        row.get(c.HUMAN_IDENTITY_NODE_ID),
                        row.get(c.STATUS),
                        beforeFailedAttempts,
                        lockedUntil,
                        attempts,
                        lock,
                        CorrelationContext.current());
            }
            throw unauthorized();
        }
        dsl.update(FW_AUTH_HUMAN_CREDENTIAL)
                .set(FW_AUTH_HUMAN_CREDENTIAL.FAILED_ATTEMPTS, 0)
                .setNull(FW_AUTH_HUMAN_CREDENTIAL.LOCKED_UNTIL)
                .set(FW_AUTH_HUMAN_CREDENTIAL.LAST_AUTHENTICATED_AT, currentOffsetDateTime())
                .set(FW_AUTH_HUMAN_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
                .where(FW_AUTH_HUMAN_CREDENTIAL.ID.eq(row.get(c.ID)))
                .execute();
        if (lockedUntil != null) {
            credentialAudit.appendUnlocked(
                    row.get(c.ID),
                    row.get(c.HUMAN_IDENTITY_NODE_ID),
                    row.get(c.STATUS),
                    beforeFailedAttempts,
                    lockedUntil,
                    CorrelationContext.current());
        }
        return new io.framework.api.auth.HumanPrincipal(
                row.get(c.HUMAN_IDENTITY_NODE_ID),
                row.get(c.ID),
                row.get(c.REVISION),
                row.get(n.revision));
    }

    private void validateInput(String name, String identifier, String password) {
        if (name == null
                || name.isBlank()
                || name.length() > 200
                || identifier == null
                || identifier.isBlank()
                || identifier.length() > 254
                || password == null
                || password.length() < 10
                || password.length() > 256) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Display name, identifier, or password does not meet requirements");
        }
    }

    private String normalize(String identifier) {
        return identifier.trim().toLowerCase(Locale.ROOT);
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid human credentials");
    }

    private void requirePasswordChangeInput(
            AuthenticatedContext context, String currentPassword, String newPassword) {
        if (context == null
                || context.humanNodeId() == null
                || currentPassword == null
                || currentPassword.isBlank()
                || currentPassword.length() > 256
                || newPassword == null
                || newPassword.isBlank()
                || newPassword.length() < 10
                || newPassword.length() > 256) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Current password and a new password of 10 to 256 characters are required");
        }
    }
}
