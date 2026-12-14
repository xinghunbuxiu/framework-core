package io.framework.core.auth.service;

import static io.framework.core.jooq.Tables.FW_AUTH_CLIENT_CREDENTIAL;

import io.framework.core.auth.authorization.AppPrincipalGuard;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.selectOne;

@Service
public class ServiceCredentialService {
    private final DSLContext dsl;
    private final AppPrincipalGuard principalGuard;
    private final SecureRandom random = new SecureRandom();

    public ServiceCredentialService(DSLContext dsl, AppPrincipalGuard principalGuard) {
        this.dsl = dsl;
        this.principalGuard = principalGuard;
    }

    @Transactional
    public ServiceCredentialDtos.IssuedCredential create(UUID instanceId, UUID identityId,
                                                          OffsetDateTime expiresAt) {
        validateExpiry(expiresAt);
        AppPrincipalGuard.PrincipalSnapshot principal = principalGuard.validate(instanceId, identityId);
        expireDueForInstance(instanceId);
        if (dsl.fetchExists(selectOne().from(FW_AUTH_CLIENT_CREDENTIAL)
            .where(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID.eq(instanceId)
                .and(FW_AUTH_CLIENT_CREDENTIAL.STATUS.eq(ServiceCredentialStatus.ACTIVE.code()))))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "An active client credential already exists for this APP Instance");
        }
        return issue(principal, expiresAt);
    }

    @Transactional
    public ServiceCredentialDtos.IssuedCredential rotate(UUID credentialId, long expectedRevision) {
        Record current = findForUpdate(credentialId);
        ensureMutableActive(current, expectedRevision);
        UUID instanceId = current.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID);
        UUID identityId = current.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID);
        AppPrincipalGuard.PrincipalSnapshot principal = principalGuard.validate(instanceId, identityId);
        OffsetDateTime expiresAt = current.get(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) {
            // Expiry is enforced by expires_at immediately; the scheduled maintenance job
            // performs the persisted ACTIVE -> EXPIRED transition in its own transaction.
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Expired credentials cannot be rotated");
        }
        int changed = dsl.update(FW_AUTH_CLIENT_CREDENTIAL)
            .set(FW_AUTH_CLIENT_CREDENTIAL.STATUS, ServiceCredentialStatus.REVOKED.code())
            .set(FW_AUTH_CLIENT_CREDENTIAL.REVOKED_AT, currentOffsetDateTime())
            .set(FW_AUTH_CLIENT_CREDENTIAL.REVISION, FW_AUTH_CLIENT_CREDENTIAL.REVISION.plus(1))
            .set(FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
            .where(FW_AUTH_CLIENT_CREDENTIAL.ID.eq(credentialId)
                .and(FW_AUTH_CLIENT_CREDENTIAL.REVISION.eq(expectedRevision))
                .and(FW_AUTH_CLIENT_CREDENTIAL.STATUS.eq(ServiceCredentialStatus.ACTIVE.code())))
            .execute();
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential revision conflict");
        return issue(principal, expiresAt);
    }

    @Transactional
    public ServiceCredentialDtos.CredentialPrincipal authenticate(String clientId, String clientSecret) {
        if (clientId == null || clientSecret == null || clientId.isBlank() || clientSecret.isBlank()) {
            throw unauthorized();
        }
        Record row = dsl.select(
                FW_AUTH_CLIENT_CREDENTIAL.ID, FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID, FW_AUTH_CLIENT_CREDENTIAL.SECRET_HASH, FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID, FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID, FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID,
                FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION, FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION, FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION, FW_AUTH_CLIENT_CREDENTIAL.STATUS, FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT, FW_AUTH_CLIENT_CREDENTIAL.REVISION)
            .from(FW_AUTH_CLIENT_CREDENTIAL)
            .where(FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID.eq(clientId))
            .forShare()
            .fetchOne();
        if (row == null || !ServiceCredentialStatus.ACTIVE.matches(row.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS))) throw unauthorized();
        String suppliedHash = hash(clientSecret);
        byte[] expected = HexFormat.of().parseHex(row.get(FW_AUTH_CLIENT_CREDENTIAL.SECRET_HASH));
        byte[] supplied = HexFormat.of().parseHex(suppliedHash);
        if (!MessageDigest.isEqual(expected, supplied)) throw unauthorized();

        OffsetDateTime expiresAt = row.get(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) throw unauthorized();

        AppPrincipalGuard.PrincipalSnapshot current = principalGuard.validate(
            row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID), row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID));
        if (!current.appNodeId().equals(row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID))
            || current.appRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION)
            || current.instanceRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION)
            || current.identityRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION)) {
            throw unauthorized();
        }
        return new ServiceCredentialDtos.CredentialPrincipal(
            row.get(FW_AUTH_CLIENT_CREDENTIAL.ID), clientId, current.appNodeId(), current.instanceNodeId(),
            current.identityNodeId(), current.appRevision(), current.instanceRevision(),
            current.identityRevision(), row.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION));
    }

    @Transactional
    public ServiceCredentialDtos.CredentialPrincipal validateTokenCredential(UUID credentialId) {
        Record row = dsl.select(
                FW_AUTH_CLIENT_CREDENTIAL.ID, FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID, FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID, FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID, FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID,
                FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION, FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION, FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION, FW_AUTH_CLIENT_CREDENTIAL.STATUS, FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT, FW_AUTH_CLIENT_CREDENTIAL.REVISION)
            .from(FW_AUTH_CLIENT_CREDENTIAL)
            .where(FW_AUTH_CLIENT_CREDENTIAL.ID.eq(credentialId))
            .forShare()
            .fetchOne();
        if (row == null || !ServiceCredentialStatus.ACTIVE.matches(row.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS))) throw unauthorized();
        OffsetDateTime expiresAt = row.get(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) throw unauthorized();
        AppPrincipalGuard.PrincipalSnapshot current = principalGuard.validate(
            row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID), row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID));
        if (!current.appNodeId().equals(row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID))
            || current.appRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION)
            || current.instanceRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION)
            || current.identityRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION)) throw unauthorized();
        return new ServiceCredentialDtos.CredentialPrincipal(
            row.get(FW_AUTH_CLIENT_CREDENTIAL.ID), row.get(FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID), current.appNodeId(),
            current.instanceNodeId(), current.identityNodeId(), current.appRevision(),
            current.instanceRevision(), current.identityRevision(), row.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION));
    }

    @Transactional
    public ServiceCredentialDtos.CredentialView suspend(UUID credentialId, long expectedRevision) {
        return transition(credentialId, expectedRevision,
            ServiceCredentialStatus.ACTIVE, ServiceCredentialStatus.SUSPENDED);
    }

    @Transactional
    public ServiceCredentialDtos.CredentialView resume(UUID credentialId, long expectedRevision) {
        Record current = findForUpdate(credentialId);
        ensureMutableSuspended(current, expectedRevision);
        UUID instanceId = current.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID);
        UUID identityId = current.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID);
        AppPrincipalGuard.PrincipalSnapshot principal = principalGuard.validate(instanceId, identityId);
        assertSnapshot(current, principal);
        OffsetDateTime expiresAt = current.get(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Expired credentials cannot be resumed");
        }
        return transition(credentialId, expectedRevision,
            ServiceCredentialStatus.SUSPENDED, ServiceCredentialStatus.ACTIVE);
    }

    @Transactional
    public ServiceCredentialDtos.CredentialView revoke(UUID credentialId, long expectedRevision) {
        Record current = findForUpdate(credentialId);
        String status = current.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS);
        if (!ServiceCredentialStatus.ACTIVE.matches(status)
            && !ServiceCredentialStatus.SUSPENDED.matches(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only active or suspended credentials can be revoked");
        }
        if (current.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION) != expectedRevision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential revision conflict");
        }
        dsl.update(FW_AUTH_CLIENT_CREDENTIAL)
            .set(FW_AUTH_CLIENT_CREDENTIAL.STATUS, ServiceCredentialStatus.REVOKED.code())
            .set(FW_AUTH_CLIENT_CREDENTIAL.REVOKED_AT, currentOffsetDateTime())
            .set(FW_AUTH_CLIENT_CREDENTIAL.REVISION, FW_AUTH_CLIENT_CREDENTIAL.REVISION.plus(1))
            .set(FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
            .where(FW_AUTH_CLIENT_CREDENTIAL.ID.eq(credentialId).and(FW_AUTH_CLIENT_CREDENTIAL.REVISION.eq(expectedRevision)))
            .execute();
        return get(credentialId);
    }

    @Transactional(readOnly = true)
    public ServiceCredentialDtos.CredentialView get(UUID credentialId) {
        Record row = dsl.select(
                FW_AUTH_CLIENT_CREDENTIAL.ID, FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID, FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID, FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID, FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID, FW_AUTH_CLIENT_CREDENTIAL.STATUS,
                FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT, FW_AUTH_CLIENT_CREDENTIAL.REVISION, FW_AUTH_CLIENT_CREDENTIAL.CREATED_AT, FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT)
            .from(FW_AUTH_CLIENT_CREDENTIAL)
            .where(FW_AUTH_CLIENT_CREDENTIAL.ID.eq(credentialId))
            .fetchOne();
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Credential not found");
        return view(row);
    }

    public int expireDue() {
        return dsl.update(FW_AUTH_CLIENT_CREDENTIAL)
            .set(FW_AUTH_CLIENT_CREDENTIAL.STATUS, ServiceCredentialStatus.EXPIRED.code())
            .set(FW_AUTH_CLIENT_CREDENTIAL.REVISION, FW_AUTH_CLIENT_CREDENTIAL.REVISION.plus(1))
            .set(FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
            .where(FW_AUTH_CLIENT_CREDENTIAL.STATUS.eq(ServiceCredentialStatus.ACTIVE.code())
                .and(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT.isNotNull())
                .and(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT.le(currentOffsetDateTime())))
            .execute();
    }

    private ServiceCredentialDtos.IssuedCredential issue(AppPrincipalGuard.PrincipalSnapshot principal,
                                                           OffsetDateTime expiresAt) {
        String clientId = "fwc_" + randomToken(18);
        String secret = "fws_" + randomToken(32);
        UUID id = UUID.randomUUID();
        dsl.insertInto(FW_AUTH_CLIENT_CREDENTIAL)
            .columns(
                FW_AUTH_CLIENT_CREDENTIAL.ID, FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID, FW_AUTH_CLIENT_CREDENTIAL.SECRET_HASH, FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID, FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID, FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID,
                FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION, FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION, FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION, FW_AUTH_CLIENT_CREDENTIAL.STATUS, FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT)
            .values(
                id, clientId, hash(secret), principal.instanceNodeId(), principal.identityNodeId(),
                principal.appNodeId(), principal.appRevision(), principal.instanceRevision(),
                principal.identityRevision(), ServiceCredentialStatus.ACTIVE.code(), expiresAt)
            .execute();
        return new ServiceCredentialDtos.IssuedCredential(id, clientId, secret,
            principal.appNodeId(), principal.instanceNodeId(), principal.identityNodeId(),
            ServiceCredentialStatus.ACTIVE.code(), expiresAt, 1);
    }

    private ServiceCredentialDtos.CredentialView transition(
        UUID id, long revision, ServiceCredentialStatus from, ServiceCredentialStatus to) {
        int changed = dsl.update(FW_AUTH_CLIENT_CREDENTIAL)
            .set(FW_AUTH_CLIENT_CREDENTIAL.STATUS, to.code())
            .set(FW_AUTH_CLIENT_CREDENTIAL.REVISION, FW_AUTH_CLIENT_CREDENTIAL.REVISION.plus(1))
            .set(FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
            .where(FW_AUTH_CLIENT_CREDENTIAL.ID.eq(id)
                .and(FW_AUTH_CLIENT_CREDENTIAL.STATUS.eq(from.code()))
                .and(FW_AUTH_CLIENT_CREDENTIAL.REVISION.eq(revision)))
            .execute();
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential state or revision conflict");
        return get(id);
    }

    private Record findForUpdate(UUID id) {
        Record row = dsl.select(
                FW_AUTH_CLIENT_CREDENTIAL.ID, FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID, FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID, FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID, FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID,
                FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION, FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION, FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION, FW_AUTH_CLIENT_CREDENTIAL.STATUS, FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT, FW_AUTH_CLIENT_CREDENTIAL.REVISION)
            .from(FW_AUTH_CLIENT_CREDENTIAL)
            .where(FW_AUTH_CLIENT_CREDENTIAL.ID.eq(id))
            .forUpdate()
            .fetchOne();
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Credential not found");
        return row;
    }

    private void ensureMutableActive(Record row, long revision) {
        if (!ServiceCredentialStatus.ACTIVE.matches(row.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS))
            || row.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION) != revision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential state or revision conflict");
        }
    }

    private void ensureMutableSuspended(Record row, long revision) {
        if (!ServiceCredentialStatus.SUSPENDED.matches(row.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS))
            || row.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION) != revision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential state or revision conflict");
        }
    }

    private void assertSnapshot(Record row, AppPrincipalGuard.PrincipalSnapshot principal) {
        if (!principal.appNodeId().equals(row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID))
            || principal.appRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION)
            || principal.instanceRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION)
            || principal.identityRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION)) {
            throw unauthorized();
        }
    }

    private void expireDueForInstance(UUID instanceId) {
        dsl.update(FW_AUTH_CLIENT_CREDENTIAL)
            .set(FW_AUTH_CLIENT_CREDENTIAL.STATUS, ServiceCredentialStatus.EXPIRED.code())
            .set(FW_AUTH_CLIENT_CREDENTIAL.REVISION, FW_AUTH_CLIENT_CREDENTIAL.REVISION.plus(1))
            .set(FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
            .where(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID.eq(instanceId)
                .and(FW_AUTH_CLIENT_CREDENTIAL.STATUS.eq(ServiceCredentialStatus.ACTIVE.code()))
                .and(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT.isNotNull())
                .and(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT.le(currentOffsetDateTime())))
            .execute();
    }

    private void validateExpiry(OffsetDateTime expiresAt) {
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Credential expiry must be in the future");
        }
    }

    private String randomToken(int bytes) {
        byte[] value = new byte[bytes];
        random.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid client credentials");
    }

    private ServiceCredentialDtos.CredentialView view(Record row) {
        return new ServiceCredentialDtos.CredentialView(
            row.get(FW_AUTH_CLIENT_CREDENTIAL.ID), row.get(FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID),
            row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID), row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID),
            row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID), row.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS),
            row.get(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT), row.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION),
            row.get(FW_AUTH_CLIENT_CREDENTIAL.CREATED_AT), row.get(FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT));
    }
}
