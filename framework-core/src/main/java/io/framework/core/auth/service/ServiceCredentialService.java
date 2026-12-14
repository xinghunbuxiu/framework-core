package io.framework.core.auth.service;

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

import static io.framework.core.auth.service.ServiceAuthTables.APP_NODE_ID;
import static io.framework.core.auth.service.ServiceAuthTables.APP_REVISION;
import static io.framework.core.auth.service.ServiceAuthTables.CLIENT_CREDENTIAL;
import static io.framework.core.auth.service.ServiceAuthTables.CLIENT_ID;
import static io.framework.core.auth.service.ServiceAuthTables.CREATED_AT;
import static io.framework.core.auth.service.ServiceAuthTables.EXPIRES_AT;
import static io.framework.core.auth.service.ServiceAuthTables.ID;
import static io.framework.core.auth.service.ServiceAuthTables.IDENTITY_NODE_ID;
import static io.framework.core.auth.service.ServiceAuthTables.IDENTITY_REVISION;
import static io.framework.core.auth.service.ServiceAuthTables.INSTANCE_NODE_ID;
import static io.framework.core.auth.service.ServiceAuthTables.INSTANCE_REVISION;
import static io.framework.core.auth.service.ServiceAuthTables.REVISION;
import static io.framework.core.auth.service.ServiceAuthTables.REVOKED_AT;
import static io.framework.core.auth.service.ServiceAuthTables.SECRET_HASH;
import static io.framework.core.auth.service.ServiceAuthTables.STATUS;
import static io.framework.core.auth.service.ServiceAuthTables.UPDATED_AT;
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
        if (dsl.fetchExists(selectOne().from(CLIENT_CREDENTIAL)
            .where(INSTANCE_NODE_ID.eq(instanceId)
                .and(STATUS.eq(ServiceCredentialStatus.ACTIVE.code()))))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "An active client credential already exists for this APP Instance");
        }
        return issue(principal, expiresAt);
    }

    @Transactional
    public ServiceCredentialDtos.IssuedCredential rotate(UUID credentialId, long expectedRevision) {
        Record current = findForUpdate(credentialId);
        ensureMutableActive(current, expectedRevision);
        UUID instanceId = current.get(INSTANCE_NODE_ID);
        UUID identityId = current.get(IDENTITY_NODE_ID);
        AppPrincipalGuard.PrincipalSnapshot principal = principalGuard.validate(instanceId, identityId);
        OffsetDateTime expiresAt = current.get(EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) {
            // Expiry is enforced by expires_at immediately; the scheduled maintenance job
            // performs the persisted ACTIVE -> EXPIRED transition in its own transaction.
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Expired credentials cannot be rotated");
        }
        int changed = dsl.update(CLIENT_CREDENTIAL)
            .set(STATUS, ServiceCredentialStatus.REVOKED.code())
            .set(REVOKED_AT, currentOffsetDateTime())
            .set(REVISION, REVISION.plus(1))
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(ID.eq(credentialId)
                .and(REVISION.eq(expectedRevision))
                .and(STATUS.eq(ServiceCredentialStatus.ACTIVE.code())))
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
                ID, CLIENT_ID, SECRET_HASH, INSTANCE_NODE_ID, IDENTITY_NODE_ID, APP_NODE_ID,
                APP_REVISION, INSTANCE_REVISION, IDENTITY_REVISION, STATUS, EXPIRES_AT, REVISION)
            .from(CLIENT_CREDENTIAL)
            .where(CLIENT_ID.eq(clientId))
            .forShare()
            .fetchOne();
        if (row == null || !ServiceCredentialStatus.ACTIVE.matches(row.get(STATUS))) throw unauthorized();
        String suppliedHash = hash(clientSecret);
        byte[] expected = HexFormat.of().parseHex(row.get(SECRET_HASH));
        byte[] supplied = HexFormat.of().parseHex(suppliedHash);
        if (!MessageDigest.isEqual(expected, supplied)) throw unauthorized();

        OffsetDateTime expiresAt = row.get(EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) throw unauthorized();

        AppPrincipalGuard.PrincipalSnapshot current = principalGuard.validate(
            row.get(INSTANCE_NODE_ID), row.get(IDENTITY_NODE_ID));
        if (!current.appNodeId().equals(row.get(APP_NODE_ID))
            || current.appRevision() != row.get(APP_REVISION)
            || current.instanceRevision() != row.get(INSTANCE_REVISION)
            || current.identityRevision() != row.get(IDENTITY_REVISION)) {
            throw unauthorized();
        }
        return new ServiceCredentialDtos.CredentialPrincipal(
            row.get(ID), clientId, current.appNodeId(), current.instanceNodeId(),
            current.identityNodeId(), current.appRevision(), current.instanceRevision(),
            current.identityRevision(), row.get(REVISION));
    }

    @Transactional
    public ServiceCredentialDtos.CredentialPrincipal validateTokenCredential(UUID credentialId) {
        Record row = dsl.select(
                ID, CLIENT_ID, INSTANCE_NODE_ID, IDENTITY_NODE_ID, APP_NODE_ID,
                APP_REVISION, INSTANCE_REVISION, IDENTITY_REVISION, STATUS, EXPIRES_AT, REVISION)
            .from(CLIENT_CREDENTIAL)
            .where(ID.eq(credentialId))
            .forShare()
            .fetchOne();
        if (row == null || !ServiceCredentialStatus.ACTIVE.matches(row.get(STATUS))) throw unauthorized();
        OffsetDateTime expiresAt = row.get(EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) throw unauthorized();
        AppPrincipalGuard.PrincipalSnapshot current = principalGuard.validate(
            row.get(INSTANCE_NODE_ID), row.get(IDENTITY_NODE_ID));
        if (!current.appNodeId().equals(row.get(APP_NODE_ID))
            || current.appRevision() != row.get(APP_REVISION)
            || current.instanceRevision() != row.get(INSTANCE_REVISION)
            || current.identityRevision() != row.get(IDENTITY_REVISION)) throw unauthorized();
        return new ServiceCredentialDtos.CredentialPrincipal(
            row.get(ID), row.get(CLIENT_ID), current.appNodeId(),
            current.instanceNodeId(), current.identityNodeId(), current.appRevision(),
            current.instanceRevision(), current.identityRevision(), row.get(REVISION));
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
        UUID instanceId = current.get(INSTANCE_NODE_ID);
        UUID identityId = current.get(IDENTITY_NODE_ID);
        AppPrincipalGuard.PrincipalSnapshot principal = principalGuard.validate(instanceId, identityId);
        assertSnapshot(current, principal);
        OffsetDateTime expiresAt = current.get(EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Expired credentials cannot be resumed");
        }
        return transition(credentialId, expectedRevision,
            ServiceCredentialStatus.SUSPENDED, ServiceCredentialStatus.ACTIVE);
    }

    @Transactional
    public ServiceCredentialDtos.CredentialView revoke(UUID credentialId, long expectedRevision) {
        Record current = findForUpdate(credentialId);
        String status = current.get(STATUS);
        if (!ServiceCredentialStatus.ACTIVE.matches(status)
            && !ServiceCredentialStatus.SUSPENDED.matches(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only active or suspended credentials can be revoked");
        }
        if (current.get(REVISION) != expectedRevision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential revision conflict");
        }
        dsl.update(CLIENT_CREDENTIAL)
            .set(STATUS, ServiceCredentialStatus.REVOKED.code())
            .set(REVOKED_AT, currentOffsetDateTime())
            .set(REVISION, REVISION.plus(1))
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(ID.eq(credentialId).and(REVISION.eq(expectedRevision)))
            .execute();
        return get(credentialId);
    }

    @Transactional(readOnly = true)
    public ServiceCredentialDtos.CredentialView get(UUID credentialId) {
        Record row = dsl.select(
                ID, CLIENT_ID, APP_NODE_ID, INSTANCE_NODE_ID, IDENTITY_NODE_ID, STATUS,
                EXPIRES_AT, REVISION, CREATED_AT, UPDATED_AT)
            .from(CLIENT_CREDENTIAL)
            .where(ID.eq(credentialId))
            .fetchOne();
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Credential not found");
        return view(row);
    }

    public int expireDue() {
        return dsl.update(CLIENT_CREDENTIAL)
            .set(STATUS, ServiceCredentialStatus.EXPIRED.code())
            .set(REVISION, REVISION.plus(1))
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(STATUS.eq(ServiceCredentialStatus.ACTIVE.code())
                .and(EXPIRES_AT.isNotNull())
                .and(EXPIRES_AT.le(currentOffsetDateTime())))
            .execute();
    }

    private ServiceCredentialDtos.IssuedCredential issue(AppPrincipalGuard.PrincipalSnapshot principal,
                                                           OffsetDateTime expiresAt) {
        String clientId = "fwc_" + randomToken(18);
        String secret = "fws_" + randomToken(32);
        UUID id = UUID.randomUUID();
        dsl.insertInto(CLIENT_CREDENTIAL)
            .columns(
                ID, CLIENT_ID, SECRET_HASH, INSTANCE_NODE_ID, IDENTITY_NODE_ID, APP_NODE_ID,
                APP_REVISION, INSTANCE_REVISION, IDENTITY_REVISION, STATUS, EXPIRES_AT)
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
        int changed = dsl.update(CLIENT_CREDENTIAL)
            .set(STATUS, to.code())
            .set(REVISION, REVISION.plus(1))
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(ID.eq(id)
                .and(STATUS.eq(from.code()))
                .and(REVISION.eq(revision)))
            .execute();
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential state or revision conflict");
        return get(id);
    }

    private Record findForUpdate(UUID id) {
        Record row = dsl.select(
                ID, CLIENT_ID, INSTANCE_NODE_ID, IDENTITY_NODE_ID, APP_NODE_ID,
                APP_REVISION, INSTANCE_REVISION, IDENTITY_REVISION, STATUS, EXPIRES_AT, REVISION)
            .from(CLIENT_CREDENTIAL)
            .where(ID.eq(id))
            .forUpdate()
            .fetchOne();
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Credential not found");
        return row;
    }

    private void ensureMutableActive(Record row, long revision) {
        if (!ServiceCredentialStatus.ACTIVE.matches(row.get(STATUS))
            || row.get(REVISION) != revision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential state or revision conflict");
        }
    }

    private void ensureMutableSuspended(Record row, long revision) {
        if (!ServiceCredentialStatus.SUSPENDED.matches(row.get(STATUS))
            || row.get(REVISION) != revision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential state or revision conflict");
        }
    }

    private void assertSnapshot(Record row, AppPrincipalGuard.PrincipalSnapshot principal) {
        if (!principal.appNodeId().equals(row.get(APP_NODE_ID))
            || principal.appRevision() != row.get(APP_REVISION)
            || principal.instanceRevision() != row.get(INSTANCE_REVISION)
            || principal.identityRevision() != row.get(IDENTITY_REVISION)) {
            throw unauthorized();
        }
    }

    private void expireDueForInstance(UUID instanceId) {
        dsl.update(CLIENT_CREDENTIAL)
            .set(STATUS, ServiceCredentialStatus.EXPIRED.code())
            .set(REVISION, REVISION.plus(1))
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(INSTANCE_NODE_ID.eq(instanceId)
                .and(STATUS.eq(ServiceCredentialStatus.ACTIVE.code()))
                .and(EXPIRES_AT.isNotNull())
                .and(EXPIRES_AT.le(currentOffsetDateTime())))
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
            row.get(ID), row.get(CLIENT_ID),
            row.get(APP_NODE_ID), row.get(INSTANCE_NODE_ID),
            row.get(IDENTITY_NODE_ID), row.get(STATUS),
            row.get(EXPIRES_AT), row.get(REVISION),
            row.get(CREATED_AT), row.get(UPDATED_AT));
    }
}
