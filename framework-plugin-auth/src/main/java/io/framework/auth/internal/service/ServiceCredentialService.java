package io.framework.auth.internal.service;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_CLIENT_CREDENTIAL;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.selectOne;

import io.framework.api.security.AppPrincipalVerifier;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.security.FrameworkServiceCredentialFile;
import io.framework.api.security.PlatformAdministration;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ServiceCredentialService {
    private final DSLContext dsl;
    private static final String ACTOR_HUMAN = "HUMAN";
    private static final String ACTOR_SYSTEM = "SYSTEM";
    private static final String SYSTEM_EXPIRY_CODE = "SERVICE_CREDENTIAL_EXPIRY";
    private static final String CLIENT_ID_PREFIX = "fwc_";
    private static final String CLIENT_SECRET_PREFIX = "fws_";

    private final AppPrincipalVerifier principalGuard;
    private final PlatformAdministration administrators;
    private final ServiceCredentialAuditRepository audit;
    private final SecureRandom random = new SecureRandom();

    public ServiceCredentialService(
            DSLContext dsl,
            AppPrincipalVerifier principalGuard,
            PlatformAdministration administrators,
            ServiceCredentialAuditRepository audit) {
        this.dsl = dsl;
        this.principalGuard = principalGuard;
        this.administrators = administrators;
        this.audit = audit;
    }

    @Transactional
    public ServiceCredentialDtos.IssuedCredential create(
            AuthenticatedContext actorContext,
            UUID instanceId,
            UUID identityId,
            OffsetDateTime expiresAt) {
        UUID actorNodeId = administrators.requireHumanAdministrator(actorContext);
        validateExpiry(expiresAt);
        AppPrincipalVerifier.PrincipalSnapshot principal =
                principalGuard.validate(instanceId, identityId);
        expireDueForInstance(instanceId);
        if (dsl.fetchExists(
                selectOne()
                        .from(FW_AUTH_CLIENT_CREDENTIAL)
                        .where(
                                FW_AUTH_CLIENT_CREDENTIAL
                                        .INSTANCE_NODE_ID
                                        .eq(instanceId)
                                        .and(
                                                FW_AUTH_CLIENT_CREDENTIAL.STATUS.eq(
                                                        ServiceCredentialStatus.ACTIVE.code()))))) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "An active client credential already exists for this APP Instance");
        }
        ServiceCredentialDtos.IssuedCredential issued = issue(principal, expiresAt);
        appendHumanEvent(
                issued.id(),
                null,
                actorNodeId,
                "CREATE",
                null,
                "ACTIVE",
                "ADMIN_CREATED",
                principal.appNodeId(),
                principal.instanceNodeId(),
                principal.identityNodeId());
        return issued;
    }

    /** 生成尚未落库的凭据材料，供内置服务的一次性文件初始化使用。 */
    public FrameworkServiceCredentialFile.Credential newCredentialMaterial() {
        return new FrameworkServiceCredentialFile.Credential(
                CLIENT_ID_PREFIX + randomToken(18), CLIENT_SECRET_PREFIX + randomToken(32));
    }

    /** 将 Framework 内置服务凭据文件与数据库身份对齐。 已撤销或已挂起的历史绝不因重启而重新激活。 */
    @Transactional
    public ServiceCredentialDtos.CredentialView ensureBuiltIn(
            AuthenticatedContext actorContext,
            UUID instanceId,
            UUID identityId,
            FrameworkServiceCredentialFile.Credential material) {
        UUID actorNodeId = administrators.requireHumanAdministrator(actorContext);
        AppPrincipalVerifier.PrincipalSnapshot principal =
                principalGuard.validate(instanceId, identityId);
        var credentials =
                dsl.select(
                                FW_AUTH_CLIENT_CREDENTIAL.ID, FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.SECRET_HASH,
                                        FW_AUTH_CLIENT_CREDENTIAL.STATUS,
                                FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID,
                                        FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID,
                                        FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION,
                                        FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT,
                                        FW_AUTH_CLIENT_CREDENTIAL.REVISION)
                        .from(FW_AUTH_CLIENT_CREDENTIAL)
                        .where(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID.eq(instanceId))
                        .orderBy(FW_AUTH_CLIENT_CREDENTIAL.CREATED_AT.asc())
                        .forUpdate()
                        .fetch();
        var active =
                credentials.stream()
                        .filter(
                                row ->
                                        ServiceCredentialStatus.ACTIVE.matches(
                                                row.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS)))
                        .toList();
        if (active.size() > 1)
            throw new IllegalStateException(
                    "Framework MCP has multiple active SERVICE credentials");
        if (active.size() == 1) {
            Record current = active.get(0);
            boolean secretMatches =
                    MessageDigest.isEqual(
                            HexFormat.of()
                                    .parseHex(current.get(FW_AUTH_CLIENT_CREDENTIAL.SECRET_HASH)),
                            HexFormat.of().parseHex(hash(material.clientSecret())));
            if (!material.clientId().equals(current.get(FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID))
                    || !secretMatches)
                throw new IllegalStateException(
                        "Framework MCP credential file does not match the active database credential");
            assertSnapshot(current, principal);
            return get(current.get(FW_AUTH_CLIENT_CREDENTIAL.ID));
        }
        if (!credentials.isEmpty())
            throw new IllegalStateException(
                    "Framework MCP SERVICE credential has history but no active credential; explicit rotation is required");

        ServiceCredentialDtos.IssuedCredential issued = issueConfigured(principal, null, material);
        appendHumanEvent(
                issued.id(),
                null,
                actorNodeId,
                "CREATE",
                null,
                "ACTIVE",
                "BUILTIN_SERVICE_BOOTSTRAP",
                principal.appNodeId(),
                principal.instanceNodeId(),
                principal.identityNodeId());
        return get(issued.id());
    }

    @Transactional(readOnly = true)
    public boolean hasCredentialHistory(UUID instanceId) {
        return dsl.fetchExists(
                selectOne()
                        .from(FW_AUTH_CLIENT_CREDENTIAL)
                        .where(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID.eq(instanceId)));
    }

    @Transactional
    public ServiceCredentialDtos.IssuedCredential rotate(
            AuthenticatedContext actorContext, UUID credentialId, long expectedRevision) {
        UUID actorNodeId = administrators.requireHumanAdministrator(actorContext);
        Record current = findForUpdate(credentialId);
        ensureMutableActive(current, expectedRevision);
        UUID instanceId = current.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID);
        UUID identityId = current.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID);
        AppPrincipalVerifier.PrincipalSnapshot principal =
                principalGuard.validate(instanceId, identityId);
        OffsetDateTime expiresAt = current.get(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) {
            // Expiry is enforced by expires_at immediately; the scheduled maintenance job
            // performs the persisted ACTIVE -> EXPIRED transition in its own transaction.
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Expired credentials cannot be rotated");
        }
        int changed =
                dsl.update(FW_AUTH_CLIENT_CREDENTIAL)
                        .set(
                                FW_AUTH_CLIENT_CREDENTIAL.STATUS,
                                ServiceCredentialStatus.REVOKED.code())
                        .set(FW_AUTH_CLIENT_CREDENTIAL.REVOKED_AT, currentOffsetDateTime())
                        .set(
                                FW_AUTH_CLIENT_CREDENTIAL.REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.REVISION.plus(1))
                        .set(FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
                        .where(
                                FW_AUTH_CLIENT_CREDENTIAL
                                        .ID
                                        .eq(credentialId)
                                        .and(
                                                FW_AUTH_CLIENT_CREDENTIAL.REVISION.eq(
                                                        expectedRevision))
                                        .and(
                                                FW_AUTH_CLIENT_CREDENTIAL.STATUS.eq(
                                                        ServiceCredentialStatus.ACTIVE.code())))
                        .execute();
        if (changed != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential revision conflict");
        ServiceCredentialDtos.IssuedCredential rotated = issue(principal, expiresAt);
        appendHumanEvent(
                credentialId,
                rotated.id(),
                actorNodeId,
                "ROTATE",
                "ACTIVE",
                "REVOKED",
                "ADMIN_ROTATED",
                principal.appNodeId(),
                principal.instanceNodeId(),
                principal.identityNodeId());
        return rotated;
    }

    @Transactional
    public ServiceCredentialDtos.CredentialPrincipal authenticate(
            String clientId, String clientSecret) {
        if (clientId == null
                || clientSecret == null
                || clientId.isBlank()
                || clientSecret.isBlank()) {
            throw unauthorized();
        }
        Record row =
                dsl.select(
                                FW_AUTH_CLIENT_CREDENTIAL.ID,
                                FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.SECRET_HASH,
                                FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.STATUS,
                                FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT,
                                FW_AUTH_CLIENT_CREDENTIAL.REVISION)
                        .from(FW_AUTH_CLIENT_CREDENTIAL)
                        .where(FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID.eq(clientId))
                        .forShare()
                        .fetchOne();
        if (row == null
                || !ServiceCredentialStatus.ACTIVE.matches(
                        row.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS))) throw unauthorized();
        String suppliedHash = hash(clientSecret);
        byte[] expected = HexFormat.of().parseHex(row.get(FW_AUTH_CLIENT_CREDENTIAL.SECRET_HASH));
        byte[] supplied = HexFormat.of().parseHex(suppliedHash);
        if (!MessageDigest.isEqual(expected, supplied)) throw unauthorized();

        OffsetDateTime expiresAt = row.get(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) throw unauthorized();

        AppPrincipalVerifier.PrincipalSnapshot current =
                principalGuard.validate(
                        row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID),
                        row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID));
        if (!current.appNodeId().equals(row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID))
                || current.appRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION)
                || current.instanceRevision()
                        != row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION)
                || current.identityRevision()
                        != row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION)) {
            throw unauthorized();
        }
        return new ServiceCredentialDtos.CredentialPrincipal(
                row.get(FW_AUTH_CLIENT_CREDENTIAL.ID),
                clientId,
                current.appNodeId(),
                current.instanceNodeId(),
                current.identityNodeId(),
                current.appRevision(),
                current.instanceRevision(),
                current.identityRevision(),
                row.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION));
    }

    @Transactional
    public ServiceCredentialDtos.CredentialPrincipal validateTokenCredential(UUID credentialId) {
        Record row =
                dsl.select(
                                FW_AUTH_CLIENT_CREDENTIAL.ID,
                                FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.STATUS,
                                FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT,
                                FW_AUTH_CLIENT_CREDENTIAL.REVISION)
                        .from(FW_AUTH_CLIENT_CREDENTIAL)
                        .where(FW_AUTH_CLIENT_CREDENTIAL.ID.eq(credentialId))
                        .forShare()
                        .fetchOne();
        if (row == null
                || !ServiceCredentialStatus.ACTIVE.matches(
                        row.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS))) throw unauthorized();
        OffsetDateTime expiresAt = row.get(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) throw unauthorized();
        AppPrincipalVerifier.PrincipalSnapshot current =
                principalGuard.validate(
                        row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID),
                        row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID));
        if (!current.appNodeId().equals(row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID))
                || current.appRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION)
                || current.instanceRevision()
                        != row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION)
                || current.identityRevision()
                        != row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION))
            throw unauthorized();
        return new ServiceCredentialDtos.CredentialPrincipal(
                row.get(FW_AUTH_CLIENT_CREDENTIAL.ID),
                row.get(FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID),
                current.appNodeId(),
                current.instanceNodeId(),
                current.identityNodeId(),
                current.appRevision(),
                current.instanceRevision(),
                current.identityRevision(),
                row.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION));
    }

    @Transactional
    public ServiceCredentialDtos.CredentialView suspend(
            AuthenticatedContext actorContext, UUID credentialId, long expectedRevision) {
        UUID actorNodeId = administrators.requireHumanAdministrator(actorContext);
        Record current = findForUpdate(credentialId);
        ensureMutableActive(current, expectedRevision);
        return transition(
                current,
                expectedRevision,
                ServiceCredentialStatus.ACTIVE,
                ServiceCredentialStatus.SUSPENDED,
                actorNodeId,
                "SUSPEND",
                "ADMIN_SUSPENDED");
    }

    @Transactional
    public ServiceCredentialDtos.CredentialView resume(
            AuthenticatedContext actorContext, UUID credentialId, long expectedRevision) {
        UUID actorNodeId = administrators.requireHumanAdministrator(actorContext);
        Record current = findForUpdate(credentialId);
        ensureMutableSuspended(current, expectedRevision);
        UUID instanceId = current.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID);
        UUID identityId = current.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID);
        AppPrincipalVerifier.PrincipalSnapshot principal =
                principalGuard.validate(instanceId, identityId);
        assertSnapshot(current, principal);
        OffsetDateTime expiresAt = current.get(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT);
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Expired credentials cannot be resumed");
        }
        return transition(
                current,
                expectedRevision,
                ServiceCredentialStatus.SUSPENDED,
                ServiceCredentialStatus.ACTIVE,
                actorNodeId,
                "RESUME",
                "ADMIN_RESUMED");
    }

    @Transactional
    public ServiceCredentialDtos.CredentialView revoke(
            AuthenticatedContext actorContext, UUID credentialId, long expectedRevision) {
        UUID actorNodeId = administrators.requireHumanAdministrator(actorContext);
        Record current = findForUpdate(credentialId);
        String status = current.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS);
        if (!ServiceCredentialStatus.ACTIVE.matches(status)
                && !ServiceCredentialStatus.SUSPENDED.matches(status)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only active or suspended credentials can be revoked");
        }
        if (current.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION) != expectedRevision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Credential revision conflict");
        }
        dsl.update(FW_AUTH_CLIENT_CREDENTIAL)
                .set(FW_AUTH_CLIENT_CREDENTIAL.STATUS, ServiceCredentialStatus.REVOKED.code())
                .set(FW_AUTH_CLIENT_CREDENTIAL.REVOKED_AT, currentOffsetDateTime())
                .set(FW_AUTH_CLIENT_CREDENTIAL.REVISION, FW_AUTH_CLIENT_CREDENTIAL.REVISION.plus(1))
                .set(FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
                .where(
                        FW_AUTH_CLIENT_CREDENTIAL
                                .ID
                                .eq(credentialId)
                                .and(FW_AUTH_CLIENT_CREDENTIAL.REVISION.eq(expectedRevision)))
                .execute();
        appendHumanEvent(
                credentialId,
                null,
                actorNodeId,
                "REVOKE",
                status,
                "REVOKED",
                "ADMIN_REVOKED",
                current.get(FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID),
                current.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID),
                current.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID));
        return get(credentialId);
    }

    @Transactional(readOnly = true)
    public ServiceCredentialDtos.CredentialView get(UUID credentialId) {
        Record row =
                dsl.select(
                                FW_AUTH_CLIENT_CREDENTIAL.ID,
                                FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.STATUS,
                                FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT,
                                FW_AUTH_CLIENT_CREDENTIAL.REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.CREATED_AT,
                                FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT)
                        .from(FW_AUTH_CLIENT_CREDENTIAL)
                        .where(FW_AUTH_CLIENT_CREDENTIAL.ID.eq(credentialId))
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Credential not found");
        return view(row);
    }

    @Transactional
    public int expireDue() {
        return expireRows(
                FW_AUTH_CLIENT_CREDENTIAL
                        .STATUS
                        .eq(ServiceCredentialStatus.ACTIVE.code())
                        .and(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT.isNotNull())
                        .and(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT.le(currentOffsetDateTime())));
    }

    private ServiceCredentialDtos.IssuedCredential issue(
            AppPrincipalVerifier.PrincipalSnapshot principal, OffsetDateTime expiresAt) {
        FrameworkServiceCredentialFile.Credential material = newCredentialMaterial();
        return issueConfigured(principal, expiresAt, material);
    }

    private ServiceCredentialDtos.IssuedCredential issueConfigured(
            AppPrincipalVerifier.PrincipalSnapshot principal,
            OffsetDateTime expiresAt,
            FrameworkServiceCredentialFile.Credential material) {
        UUID id = UUID.randomUUID();
        dsl.insertInto(FW_AUTH_CLIENT_CREDENTIAL)
                .columns(
                        FW_AUTH_CLIENT_CREDENTIAL.ID,
                        FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID,
                        FW_AUTH_CLIENT_CREDENTIAL.SECRET_HASH,
                        FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID,
                        FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID,
                        FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID,
                        FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION,
                        FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION,
                        FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION,
                        FW_AUTH_CLIENT_CREDENTIAL.STATUS,
                        FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT)
                .values(
                        id,
                        material.clientId(),
                        hash(material.clientSecret()),
                        principal.instanceNodeId(),
                        principal.identityNodeId(),
                        principal.appNodeId(),
                        principal.appRevision(),
                        principal.instanceRevision(),
                        principal.identityRevision(),
                        ServiceCredentialStatus.ACTIVE.code(),
                        expiresAt)
                .execute();
        return new ServiceCredentialDtos.IssuedCredential(
                id,
                material.clientId(),
                material.clientSecret(),
                principal.appNodeId(),
                principal.instanceNodeId(),
                principal.identityNodeId(),
                ServiceCredentialStatus.ACTIVE.code(),
                expiresAt,
                1);
    }

    private ServiceCredentialDtos.CredentialView transition(
            Record current,
            long revision,
            ServiceCredentialStatus from,
            ServiceCredentialStatus to,
            UUID actorNodeId,
            String operation,
            String reasonCode) {
        UUID id = current.get(FW_AUTH_CLIENT_CREDENTIAL.ID);
        int changed =
                dsl.update(FW_AUTH_CLIENT_CREDENTIAL)
                        .set(FW_AUTH_CLIENT_CREDENTIAL.STATUS, to.code())
                        .set(
                                FW_AUTH_CLIENT_CREDENTIAL.REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.REVISION.plus(1))
                        .set(FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
                        .where(
                                FW_AUTH_CLIENT_CREDENTIAL
                                        .ID
                                        .eq(id)
                                        .and(FW_AUTH_CLIENT_CREDENTIAL.STATUS.eq(from.code()))
                                        .and(FW_AUTH_CLIENT_CREDENTIAL.REVISION.eq(revision)))
                        .execute();
        if (changed != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Credential state or revision conflict");
        appendHumanEvent(
                id,
                null,
                actorNodeId,
                operation,
                from.code(),
                to.code(),
                reasonCode,
                current.get(FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID),
                current.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID),
                current.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID));
        return get(id);
    }

    private Record findForUpdate(UUID id) {
        Record row =
                dsl.select(
                                FW_AUTH_CLIENT_CREDENTIAL.ID,
                                FW_AUTH_CLIENT_CREDENTIAL.CLIENT_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION,
                                FW_AUTH_CLIENT_CREDENTIAL.STATUS,
                                FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT,
                                FW_AUTH_CLIENT_CREDENTIAL.REVISION)
                        .from(FW_AUTH_CLIENT_CREDENTIAL)
                        .where(FW_AUTH_CLIENT_CREDENTIAL.ID.eq(id))
                        .forUpdate()
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Credential not found");
        return row;
    }

    private void ensureMutableActive(Record row, long revision) {
        if (!ServiceCredentialStatus.ACTIVE.matches(row.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS))
                || row.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION) != revision) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Credential state or revision conflict");
        }
    }

    private void ensureMutableSuspended(Record row, long revision) {
        if (!ServiceCredentialStatus.SUSPENDED.matches(row.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS))
                || row.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION) != revision) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Credential state or revision conflict");
        }
    }

    private void assertSnapshot(Record row, AppPrincipalVerifier.PrincipalSnapshot principal) {
        if (!principal.appNodeId().equals(row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID))
                || principal.appRevision() != row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_REVISION)
                || principal.instanceRevision()
                        != row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_REVISION)
                || principal.identityRevision()
                        != row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_REVISION)) {
            throw unauthorized();
        }
    }

    private void expireDueForInstance(UUID instanceId) {
        expireRows(
                FW_AUTH_CLIENT_CREDENTIAL
                        .INSTANCE_NODE_ID
                        .eq(instanceId)
                        .and(
                                FW_AUTH_CLIENT_CREDENTIAL.STATUS.eq(
                                        ServiceCredentialStatus.ACTIVE.code()))
                        .and(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT.isNotNull())
                        .and(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT.le(currentOffsetDateTime())));
    }

    private int expireRows(Condition dueCondition) {
        var due =
                dsl.select(
                                FW_AUTH_CLIENT_CREDENTIAL.ID,
                                FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID,
                                FW_AUTH_CLIENT_CREDENTIAL.REVISION)
                        .from(FW_AUTH_CLIENT_CREDENTIAL)
                        .where(dueCondition)
                        .orderBy(FW_AUTH_CLIENT_CREDENTIAL.ID)
                        .forUpdate()
                        .fetch();
        int expired = 0;
        for (Record row : due) {
            UUID id = row.get(FW_AUTH_CLIENT_CREDENTIAL.ID);
            int changed =
                    dsl.update(FW_AUTH_CLIENT_CREDENTIAL)
                            .set(
                                    FW_AUTH_CLIENT_CREDENTIAL.STATUS,
                                    ServiceCredentialStatus.EXPIRED.code())
                            .set(
                                    FW_AUTH_CLIENT_CREDENTIAL.REVISION,
                                    FW_AUTH_CLIENT_CREDENTIAL.REVISION.plus(1))
                            .set(FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT, currentOffsetDateTime())
                            .where(
                                    FW_AUTH_CLIENT_CREDENTIAL
                                            .ID
                                            .eq(id)
                                            .and(
                                                    FW_AUTH_CLIENT_CREDENTIAL.STATUS.eq(
                                                            ServiceCredentialStatus.ACTIVE.code()))
                                            .and(
                                                    FW_AUTH_CLIENT_CREDENTIAL.REVISION.eq(
                                                            row.get(
                                                                    FW_AUTH_CLIENT_CREDENTIAL
                                                                            .REVISION))))
                            .execute();
            if (changed != 1) continue;
            audit.append(
                    new ServiceCredentialAuditRepository.Event(
                            id,
                            null,
                            ACTOR_SYSTEM,
                            null,
                            SYSTEM_EXPIRY_CODE,
                            "EXPIRE",
                            "ACTIVE",
                            "EXPIRED",
                            "CREDENTIAL_EXPIRED",
                            row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID),
                            row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID),
                            row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID),
                            null));
            expired++;
        }
        return expired;
    }

    private void appendHumanEvent(
            UUID credentialId,
            UUID relatedCredentialId,
            UUID actorNodeId,
            String operation,
            String beforeStatus,
            String afterStatus,
            String reasonCode,
            UUID appNodeId,
            UUID instanceNodeId,
            UUID identityNodeId) {
        audit.append(
                new ServiceCredentialAuditRepository.Event(
                        credentialId,
                        relatedCredentialId,
                        ACTOR_HUMAN,
                        actorNodeId,
                        null,
                        operation,
                        beforeStatus,
                        afterStatus,
                        reasonCode,
                        appNodeId,
                        instanceNodeId,
                        identityNodeId,
                        null));
    }

    private void validateExpiry(OffsetDateTime expiresAt) {
        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Credential expiry must be in the future");
        }
    }

    private String randomToken(int bytes) {
        byte[] value = new byte[bytes];
        random.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private String hash(String value) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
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
                row.get(FW_AUTH_CLIENT_CREDENTIAL.APP_NODE_ID),
                        row.get(FW_AUTH_CLIENT_CREDENTIAL.INSTANCE_NODE_ID),
                row.get(FW_AUTH_CLIENT_CREDENTIAL.IDENTITY_NODE_ID),
                        row.get(FW_AUTH_CLIENT_CREDENTIAL.STATUS),
                row.get(FW_AUTH_CLIENT_CREDENTIAL.EXPIRES_AT),
                        row.get(FW_AUTH_CLIENT_CREDENTIAL.REVISION),
                row.get(FW_AUTH_CLIENT_CREDENTIAL.CREATED_AT),
                        row.get(FW_AUTH_CLIENT_CREDENTIAL.UPDATED_AT));
    }
}
