package io.framework.core.auth.service;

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

import io.framework.core.auth.authorization.AppPrincipalGuard;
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
        if (dsl.fetchExists(dsl.selectOne().from("fw_auth_client_credential")
            .where(org.jooq.impl.DSL.field("instance_node_id").eq(instanceId)
                .and(org.jooq.impl.DSL.field("status").eq("ACTIVE"))))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "An active client credential already exists for this APP Instance");
        }
        return issue(principal, expiresAt);
    }

    @Transactional
    public ServiceCredentialDtos.IssuedCredential rotate(UUID credentialId, long expectedRevision) {
        Record current = findForUpdate(credentialId);
        ensureMutableActive(current, expectedRevision);
        UUID instanceId = current.get("instance_node_id", UUID.class);
        UUID identityId = current.get("identity_node_id", UUID.class);
        AppPrincipalGuard.PrincipalSnapshot principal = principalGuard.validate(instanceId, identityId);
        OffsetDateTime expiresAt = current.get("expires_at", OffsetDateTime.class);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) {
            // Expiry is enforced by expires_at immediately; the scheduled maintenance job
            // performs the persisted ACTIVE -> EXPIRED transition in its own transaction.
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Expired credentials cannot be rotated");
        }
        int changed = dsl.execute("""
            UPDATE fw_auth_client_credential
            SET status='REVOKED',revoked_at=CURRENT_TIMESTAMP,
                revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND revision=? AND status='ACTIVE'
            """, credentialId, expectedRevision);
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential revision conflict");
        return issue(principal, expiresAt);
    }

    @Transactional
    public ServiceCredentialDtos.CredentialPrincipal authenticate(String clientId, String clientSecret) {
        if (clientId == null || clientSecret == null || clientId.isBlank() || clientSecret.isBlank()) {
            throw unauthorized();
        }
        Record row = dsl.fetchOne("""
            SELECT id,client_id,secret_hash,instance_node_id,identity_node_id,app_node_id,
                   app_revision,instance_revision,identity_revision,status,expires_at,revision
            FROM fw_auth_client_credential WHERE client_id=? FOR SHARE
            """, clientId);
        if (row == null || !"ACTIVE".equals(row.get("status", String.class))) throw unauthorized();
        String suppliedHash = hash(clientSecret);
        byte[] expected = HexFormat.of().parseHex(row.get("secret_hash", String.class));
        byte[] supplied = HexFormat.of().parseHex(suppliedHash);
        if (!MessageDigest.isEqual(expected, supplied)) throw unauthorized();

        OffsetDateTime expiresAt = row.get("expires_at", OffsetDateTime.class);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) throw unauthorized();

        AppPrincipalGuard.PrincipalSnapshot current = principalGuard.validate(
            row.get("instance_node_id", UUID.class), row.get("identity_node_id", UUID.class));
        if (!current.appNodeId().equals(row.get("app_node_id", UUID.class))
            || current.appRevision() != row.get("app_revision", Long.class)
            || current.instanceRevision() != row.get("instance_revision", Long.class)
            || current.identityRevision() != row.get("identity_revision", Long.class)) {
            throw unauthorized();
        }
        return new ServiceCredentialDtos.CredentialPrincipal(
            row.get("id", UUID.class), clientId, current.appNodeId(), current.instanceNodeId(),
            current.identityNodeId(), current.appRevision(), current.instanceRevision(),
            current.identityRevision(), row.get("revision", Long.class));
    }

    @Transactional
    public ServiceCredentialDtos.CredentialPrincipal validateTokenCredential(UUID credentialId) {
        Record row = dsl.fetchOne("""
            SELECT id,client_id,instance_node_id,identity_node_id,app_node_id,
                   app_revision,instance_revision,identity_revision,status,expires_at,revision
            FROM fw_auth_client_credential WHERE id=? FOR SHARE
            """, credentialId);
        if (row == null || !"ACTIVE".equals(row.get("status", String.class))) throw unauthorized();
        OffsetDateTime expiresAt = row.get("expires_at", OffsetDateTime.class);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) throw unauthorized();
        AppPrincipalGuard.PrincipalSnapshot current = principalGuard.validate(
            row.get("instance_node_id", UUID.class), row.get("identity_node_id", UUID.class));
        if (!current.appNodeId().equals(row.get("app_node_id", UUID.class))
            || current.appRevision() != row.get("app_revision", Long.class)
            || current.instanceRevision() != row.get("instance_revision", Long.class)
            || current.identityRevision() != row.get("identity_revision", Long.class)) throw unauthorized();
        return new ServiceCredentialDtos.CredentialPrincipal(
            row.get("id", UUID.class), row.get("client_id", String.class), current.appNodeId(),
            current.instanceNodeId(), current.identityNodeId(), current.appRevision(),
            current.instanceRevision(), current.identityRevision(), row.get("revision", Long.class));
    }

    @Transactional
    public ServiceCredentialDtos.CredentialView suspend(UUID credentialId, long expectedRevision) {
        return transition(credentialId, expectedRevision, "ACTIVE", "SUSPENDED");
    }

    @Transactional
    public ServiceCredentialDtos.CredentialView resume(UUID credentialId, long expectedRevision) {
        Record current = findForUpdate(credentialId);
        ensureMutableSuspended(current, expectedRevision);
        UUID instanceId = current.get("instance_node_id", UUID.class);
        UUID identityId = current.get("identity_node_id", UUID.class);
        AppPrincipalGuard.PrincipalSnapshot principal = principalGuard.validate(instanceId, identityId);
        assertSnapshot(current, principal);
        OffsetDateTime expiresAt = current.get("expires_at", OffsetDateTime.class);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Expired credentials cannot be resumed");
        }
        return transition(credentialId, expectedRevision, "SUSPENDED", "ACTIVE");
    }

    @Transactional
    public ServiceCredentialDtos.CredentialView revoke(UUID credentialId, long expectedRevision) {
        Record current = findForUpdate(credentialId);
        if (!"ACTIVE".equals(current.get("status", String.class))
            && !"SUSPENDED".equals(current.get("status", String.class))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only active or suspended credentials can be revoked");
        }
        if (current.get("revision", Long.class) != expectedRevision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential revision conflict");
        }
        dsl.execute("""
            UPDATE fw_auth_client_credential
            SET status='REVOKED',revoked_at=CURRENT_TIMESTAMP,
                revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND revision=?
            """, credentialId, expectedRevision);
        return get(credentialId);
    }

    @Transactional(readOnly = true)
    public ServiceCredentialDtos.CredentialView get(UUID credentialId) {
        Record row = dsl.fetchOne("""
            SELECT id,client_id,app_node_id,instance_node_id,identity_node_id,status,
                   expires_at,revision,created_at,updated_at
            FROM fw_auth_client_credential WHERE id=?
            """, credentialId);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Credential not found");
        return view(row);
    }

    public int expireDue() {
        return dsl.execute("""
            UPDATE fw_auth_client_credential
            SET status='EXPIRED',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE status='ACTIVE' AND expires_at IS NOT NULL AND expires_at <= CURRENT_TIMESTAMP
            """);
    }

    private ServiceCredentialDtos.IssuedCredential issue(AppPrincipalGuard.PrincipalSnapshot principal,
                                                           OffsetDateTime expiresAt) {
        String clientId = "fwc_" + randomToken(18);
        String secret = "fws_" + randomToken(32);
        UUID id = UUID.randomUUID();
        dsl.execute("""
            INSERT INTO fw_auth_client_credential
              (id,client_id,secret_hash,instance_node_id,identity_node_id,app_node_id,
               app_revision,instance_revision,identity_revision,status,expires_at)
            VALUES (?,?,?,?,?,?,?, ?,?,'ACTIVE',?::timestamptz)
            """, id, clientId, hash(secret), principal.instanceNodeId(), principal.identityNodeId(),
            principal.appNodeId(), principal.appRevision(), principal.instanceRevision(),
            principal.identityRevision(), expiresAt);
        return new ServiceCredentialDtos.IssuedCredential(id, clientId, secret,
            principal.appNodeId(), principal.instanceNodeId(), principal.identityNodeId(),
            "ACTIVE", expiresAt, 1);
    }

    private ServiceCredentialDtos.CredentialView transition(UUID id, long revision,
                                                              String from, String to) {
        int changed = dsl.execute("""
            UPDATE fw_auth_client_credential
            SET status=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND status=? AND revision=?
            """, to, id, from, revision);
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential state or revision conflict");
        return get(id);
    }

    private Record findForUpdate(UUID id) {
        Record row = dsl.fetchOne("""
            SELECT id,client_id,instance_node_id,identity_node_id,app_node_id,
                   app_revision,instance_revision,identity_revision,status,expires_at,revision
            FROM fw_auth_client_credential WHERE id=? FOR UPDATE
            """, id);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Credential not found");
        return row;
    }

    private void ensureMutableActive(Record row, long revision) {
        if (!"ACTIVE".equals(row.get("status", String.class))
            || row.get("revision", Long.class) != revision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential state or revision conflict");
        }
    }

    private void ensureMutableSuspended(Record row, long revision) {
        if (!"SUSPENDED".equals(row.get("status", String.class))
            || row.get("revision", Long.class) != revision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential state or revision conflict");
        }
    }

    private void assertSnapshot(Record row, AppPrincipalGuard.PrincipalSnapshot principal) {
        if (!principal.appNodeId().equals(row.get("app_node_id", UUID.class))
            || principal.appRevision() != row.get("app_revision", Long.class)
            || principal.instanceRevision() != row.get("instance_revision", Long.class)
            || principal.identityRevision() != row.get("identity_revision", Long.class)) {
            throw unauthorized();
        }
    }

    private void expireDueForInstance(UUID instanceId) {
        dsl.execute("""
            UPDATE fw_auth_client_credential
            SET status='EXPIRED',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE instance_node_id=? AND status='ACTIVE'
              AND expires_at IS NOT NULL AND expires_at <= CURRENT_TIMESTAMP
            """, instanceId);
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
            row.get("id", UUID.class), row.get("client_id", String.class),
            row.get("app_node_id", UUID.class), row.get("instance_node_id", UUID.class),
            row.get("identity_node_id", UUID.class), row.get("status", String.class),
            row.get("expires_at", OffsetDateTime.class), row.get("revision", Long.class),
            row.get("created_at", OffsetDateTime.class), row.get("updated_at", OffsetDateTime.class));
    }
}
