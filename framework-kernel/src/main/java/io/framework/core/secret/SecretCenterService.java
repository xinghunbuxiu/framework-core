package io.framework.core.secret;

import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.trueCondition;

import io.framework.api.app.AppScope;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.records.FwSecretMaterialRecord;
import io.framework.core.jooq.tables.records.FwSecretRefRecord;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 密钥中心持久状态：句柄元数据 + 托管密文。 Gate DTO 永不包含明文；明文解析接口仅供进程内使用。 */
@Service
public class SecretCenterService implements SecretMaterialAccess {
    private final DSLContext dsl;
    private final SecretMaterialCrypto crypto;
    private final PlatformAdministratorGuard administrators;

    public SecretCenterService(
            DSLContext dsl,
            SecretMaterialCrypto crypto,
            PlatformAdministratorGuard administrators) {
        this.dsl = dsl;
        this.crypto = crypto;
        this.administrators = administrators;
    }

    @Transactional
    public SecretRefView register(
            String secretRef,
            String usageType,
            String provider,
            String providerRef,
            String ownerAppCode,
            String remark,
            AuthenticatedContext context) {
        administrators.requireHumanAdministrator(context);
        String handle = SecretRefs.requireHandle(secretRef, "secretRef");
        String usage = SecretCodes.requireUsageType(usageType);
        String resolvedProvider = SecretCodes.requireProvider(provider);
        String resolvedProviderRef = normalizeProviderRef(resolvedProvider, providerRef, handle);
        String owner = blankToNull(ownerAppCode);
        String note = blankToNull(remark);
        OffsetDateTime now = OffsetDateTime.now();

        FwSecretRefRecord existing =
                dsl.selectFrom(Tables.FW_SECRET_REF)
                        .where(Tables.FW_SECRET_REF.REF_ID.eq(handle))
                        .fetchOne();
        if (existing == null) {
            dsl.insertInto(Tables.FW_SECRET_REF)
                    .set(Tables.FW_SECRET_REF.REF_ID, handle)
                    .set(Tables.FW_SECRET_REF.REF_KIND, SecretRefs.refKind(handle))
                    .set(Tables.FW_SECRET_REF.USAGE_TYPE, usage)
                    .set(Tables.FW_SECRET_REF.PROVIDER, resolvedProvider)
                    .set(Tables.FW_SECRET_REF.PROVIDER_REF, resolvedProviderRef)
                    .set(Tables.FW_SECRET_REF.OWNER_APP_CODE, owner)
                    .set(Tables.FW_SECRET_REF.STATUS, SecretCodes.STATUS_ACTIVE)
                    .set(Tables.FW_SECRET_REF.REMARK, note)
                    .set(Tables.FW_SECRET_REF.REVISION, 1L)
                    .set(Tables.FW_SECRET_REF.CREATED_AT, now)
                    .set(Tables.FW_SECRET_REF.UPDATED_AT, now)
                    .execute();
        } else {
            int updated =
                    dsl.update(Tables.FW_SECRET_REF)
                            .set(Tables.FW_SECRET_REF.USAGE_TYPE, usage)
                            .set(Tables.FW_SECRET_REF.PROVIDER, resolvedProvider)
                            .set(Tables.FW_SECRET_REF.PROVIDER_REF, resolvedProviderRef)
                            .set(Tables.FW_SECRET_REF.OWNER_APP_CODE, owner)
                            .set(Tables.FW_SECRET_REF.REMARK, note)
                            .set(Tables.FW_SECRET_REF.STATUS, SecretCodes.STATUS_ACTIVE)
                            .set(Tables.FW_SECRET_REF.REVISION, existing.getRevision() + 1)
                            .set(Tables.FW_SECRET_REF.UPDATED_AT, currentOffsetDateTime())
                            .where(
                                    Tables.FW_SECRET_REF
                                            .REF_ID
                                            .eq(handle)
                                            .and(
                                                    Tables.FW_SECRET_REF.REVISION.eq(
                                                            existing.getRevision())))
                            .execute();
            if (updated != 1)
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Secret ref changed concurrently");
        }
        return getRequired(handle);
    }

    @Transactional(readOnly = true)
    public SecretRefPage list(
            String usageType, String ownerAppCode, int limit, AuthenticatedContext context) {
        administrators.requireHumanAdministrator(context);
        if (limit < 1 || limit > 200)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "limit must be between 1 and 200");
        Condition condition = trueCondition();
        if (usageType != null && !usageType.isBlank())
            condition =
                    condition.and(
                            Tables.FW_SECRET_REF.USAGE_TYPE.eq(
                                    SecretCodes.requireUsageType(usageType)));
        if (ownerAppCode != null && !ownerAppCode.isBlank())
            condition = condition.and(Tables.FW_SECRET_REF.OWNER_APP_CODE.eq(ownerAppCode.trim()));
        List<FwSecretRefRecord> rows =
                dsl.selectFrom(Tables.FW_SECRET_REF)
                        .where(condition)
                        .orderBy(Tables.FW_SECRET_REF.REF_ID.asc())
                        .limit(limit)
                        .fetch();
        Set<String> materials =
                materialPresence(rows.stream().map(FwSecretRefRecord::getRefId).toList());
        return new SecretRefPage(
                rows.stream().map(row -> toView(row, materials.contains(row.getRefId()))).toList());
    }

    @Transactional(readOnly = true)
    public SecretRefView get(String secretRef, AuthenticatedContext context) {
        administrators.requireHumanAdministrator(context);
        return getRequired(SecretRefs.requireHandle(secretRef, "secretRef"));
    }

    @Transactional
    public SecretRefView putMaterial(
            String secretRef, String plaintext, AuthenticatedContext context) {
        administrators.requireHumanAdministrator(context);
        String handle = SecretRefs.requireHandle(secretRef, "secretRef");
        FwSecretRefRecord ref = requireActiveRow(handle);
        if (!SecretCodes.PROVIDER_MANAGED.equals(ref.getProvider()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only MANAGED secret refs accept uploaded material");
        SecretMaterialCrypto.Sealed sealed = crypto.seal(plaintext);
        OffsetDateTime now = OffsetDateTime.now();
        int upserted =
                dsl.insertInto(Tables.FW_SECRET_MATERIAL)
                        .set(Tables.FW_SECRET_MATERIAL.REF_ID, handle)
                        .set(Tables.FW_SECRET_MATERIAL.CIPHER_B64, sealed.cipherB64())
                        .set(Tables.FW_SECRET_MATERIAL.NONCE_B64, sealed.nonceB64())
                        .set(Tables.FW_SECRET_MATERIAL.KEY_VERSION, sealed.keyVersion())
                        .set(Tables.FW_SECRET_MATERIAL.CONTENT_SHA256, sealed.contentSha256())
                        .set(Tables.FW_SECRET_MATERIAL.BYTE_LENGTH, sealed.byteLength())
                        .set(Tables.FW_SECRET_MATERIAL.CREATED_AT, now)
                        .set(Tables.FW_SECRET_MATERIAL.UPDATED_AT, now)
                        .onConflict(Tables.FW_SECRET_MATERIAL.REF_ID)
                        .doUpdate()
                        .set(Tables.FW_SECRET_MATERIAL.CIPHER_B64, sealed.cipherB64())
                        .set(Tables.FW_SECRET_MATERIAL.NONCE_B64, sealed.nonceB64())
                        .set(Tables.FW_SECRET_MATERIAL.KEY_VERSION, sealed.keyVersion())
                        .set(Tables.FW_SECRET_MATERIAL.CONTENT_SHA256, sealed.contentSha256())
                        .set(Tables.FW_SECRET_MATERIAL.BYTE_LENGTH, sealed.byteLength())
                        .set(Tables.FW_SECRET_MATERIAL.UPDATED_AT, currentOffsetDateTime())
                        .execute();
        if (upserted < 1)
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR, "Secret material write failed");
        dsl.update(Tables.FW_SECRET_REF)
                .set(Tables.FW_SECRET_REF.REVISION, Tables.FW_SECRET_REF.REVISION.plus(1))
                .set(Tables.FW_SECRET_REF.UPDATED_AT, currentOffsetDateTime())
                .where(Tables.FW_SECRET_REF.REF_ID.eq(handle))
                .execute();
        return getRequired(handle);
    }

    @Override
    @Transactional(readOnly = true)
    public void assertRegistered(String secretRef) {
        requireActiveRow(SecretRefs.requireHandle(secretRef, "secretRef"));
    }

    @Override
    @Transactional(readOnly = true)
    public void assertUsableByOwnerApp(String secretRef, String ownerAppCode) {
        String handle = SecretRefs.requireHandle(secretRef, "secretRef");
        String owner = resolveOwner(ownerAppCode);
        // Missing / inactive / unbound / wrong-owner → identical NOT_FOUND (no probe oracle).
        boolean usable =
                dsl.fetchExists(
                        Tables.FW_SECRET_REF,
                        Tables.FW_SECRET_REF
                                .REF_ID
                                .eq(handle)
                                .and(Tables.FW_SECRET_REF.OWNER_APP_CODE.eq(owner))
                                .and(Tables.FW_SECRET_REF.STATUS.eq(SecretCodes.STATUS_ACTIVE)));
        if (!usable)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Secret ref not found");
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasMaterial(String secretRef) {
        String handle = SecretRefs.requireHandle(secretRef, "secretRef");
        return dsl.fetchExists(
                Tables.FW_SECRET_MATERIAL, Tables.FW_SECRET_MATERIAL.REF_ID.eq(handle));
    }

    @Override
    @Transactional
    public String resolvePlaintextForOwner(String secretRef, String ownerAppCode) {
        String handle = SecretRefs.requireHandle(secretRef, "secretRef");
        String owner = resolveOwner(ownerAppCode);
        FwSecretRefRecord row =
                dsl.selectFrom(Tables.FW_SECRET_REF)
                        .where(
                                Tables.FW_SECRET_REF
                                        .REF_ID
                                        .eq(handle)
                                        .and(Tables.FW_SECRET_REF.OWNER_APP_CODE.eq(owner))
                                        .and(
                                                Tables.FW_SECRET_REF.STATUS.eq(
                                                        SecretCodes.STATUS_ACTIVE)))
                        .forUpdate()
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Secret ref not found");
        return resolvePlaintext(row);
    }

    @Override
    @Deprecated(forRemoval = false)
    @Transactional
    public String resolvePlaintext(String secretRef) {
        String handle = SecretRefs.requireHandle(secretRef, "secretRef");
        FwSecretRefRecord row =
                dsl.selectFrom(Tables.FW_SECRET_REF)
                        .where(
                                Tables.FW_SECRET_REF
                                        .REF_ID
                                        .eq(handle)
                                        .and(Tables.FW_SECRET_REF.OWNER_APP_CODE.isNull())
                                        .and(
                                                Tables.FW_SECRET_REF.STATUS.eq(
                                                        SecretCodes.STATUS_ACTIVE)))
                        .forUpdate()
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Secret ref not found");
        return resolvePlaintext(row);
    }

    private String resolvePlaintext(FwSecretRefRecord row) {
        if (SecretCodes.PROVIDER_ENV.equals(row.getProvider())) {
            String envName = row.getProviderRef();
            if (envName == null || envName.isBlank())
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "ENV secret ref has no providerRef");
            String value = System.getenv(envName.trim());
            if (value == null || value.isEmpty())
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "ENV secret material is not present: " + envName);
            return value;
        }
        FwSecretMaterialRecord material =
                dsl.selectFrom(Tables.FW_SECRET_MATERIAL)
                        .where(Tables.FW_SECRET_MATERIAL.REF_ID.eq(row.getRefId()))
                        .fetchOne();
        if (material == null)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Managed secret material is missing");
        return crypto.open(
                material.getCipherB64(), material.getNonceB64(), material.getKeyVersion());
    }

    private static String resolveOwner(String ownerAppCode) {
        try {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        } catch (AppScope.AppScopeRequiredException
                | AppScope.AppScopeMismatchException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, exception.getMessage(), exception);
        }
    }

    /** 将仍使用历史密钥的托管密文重加密到活动密钥版本。 可安全重复执行；单条失败不中断其余条目，禁止在未验证可解密前删除旧密钥。 */
    @Transactional
    public ReencryptResult reencryptToActiveKey(AuthenticatedContext context) {
        administrators.requireHumanAdministrator(context);
        String active = crypto.keyVersion();
        List<FwSecretMaterialRecord> rows = dsl.selectFrom(Tables.FW_SECRET_MATERIAL).fetch();
        int alreadyActive = 0;
        int reencrypted = 0;
        int failed = 0;
        for (FwSecretMaterialRecord material : rows) {
            if (active.equals(material.getKeyVersion())) {
                alreadyActive++;
                continue;
            }
            try {
                String plaintext =
                        crypto.open(
                                material.getCipherB64(),
                                material.getNonceB64(),
                                material.getKeyVersion());
                SecretMaterialCrypto.Sealed sealed = crypto.seal(plaintext);
                if (!active.equals(sealed.keyVersion()))
                    throw new IllegalStateException("seal did not use active keyVersion");
                if (!sealed.contentSha256().equals(material.getContentSha256()))
                    throw new IllegalStateException("reencrypt content digest mismatch");
                int updated =
                        dsl.update(Tables.FW_SECRET_MATERIAL)
                                .set(Tables.FW_SECRET_MATERIAL.CIPHER_B64, sealed.cipherB64())
                                .set(Tables.FW_SECRET_MATERIAL.NONCE_B64, sealed.nonceB64())
                                .set(Tables.FW_SECRET_MATERIAL.KEY_VERSION, sealed.keyVersion())
                                .set(
                                        Tables.FW_SECRET_MATERIAL.CONTENT_SHA256,
                                        sealed.contentSha256())
                                .set(Tables.FW_SECRET_MATERIAL.BYTE_LENGTH, sealed.byteLength())
                                .set(Tables.FW_SECRET_MATERIAL.UPDATED_AT, currentOffsetDateTime())
                                .where(
                                        Tables.FW_SECRET_MATERIAL
                                                .REF_ID
                                                .eq(material.getRefId())
                                                .and(
                                                        Tables.FW_SECRET_MATERIAL.KEY_VERSION.eq(
                                                                material.getKeyVersion()))
                                                .and(
                                                        Tables.FW_SECRET_MATERIAL.CONTENT_SHA256.eq(
                                                                material.getContentSha256())))
                                .execute();
                if (updated != 1)
                    throw new IllegalStateException("concurrent material change during reencrypt");
                dsl.update(Tables.FW_SECRET_REF)
                        .set(Tables.FW_SECRET_REF.REVISION, Tables.FW_SECRET_REF.REVISION.plus(1))
                        .set(Tables.FW_SECRET_REF.UPDATED_AT, currentOffsetDateTime())
                        .where(Tables.FW_SECRET_REF.REF_ID.eq(material.getRefId()))
                        .execute();
                reencrypted++;
            } catch (RuntimeException exception) {
                failed++;
            }
        }
        return new ReencryptResult(
                active,
                crypto.keyRing().knownVersions().stream().sorted().toList(),
                rows.size(),
                alreadyActive,
                reencrypted,
                failed);
    }

    @Transactional(readOnly = true)
    public KeyRingStatus keyRingStatus(AuthenticatedContext context) {
        administrators.requireHumanAdministrator(context);
        String active = crypto.keyVersion();
        long pending =
                dsl.fetchCount(
                        Tables.FW_SECRET_MATERIAL,
                        Tables.FW_SECRET_MATERIAL.KEY_VERSION.ne(active));
        return new KeyRingStatus(
                active, crypto.keyRing().knownVersions().stream().sorted().toList(), pending);
    }

    private SecretRefView getRequired(String handle) {
        FwSecretRefRecord row =
                dsl.selectFrom(Tables.FW_SECRET_REF)
                        .where(Tables.FW_SECRET_REF.REF_ID.eq(handle))
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Secret ref not found");
        return toView(row, hasMaterial(handle));
    }

    private FwSecretRefRecord requireActiveRow(String handle) {
        FwSecretRefRecord row =
                dsl.selectFrom(Tables.FW_SECRET_REF)
                        .where(Tables.FW_SECRET_REF.REF_ID.eq(handle))
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Secret ref is not registered");
        if (!SecretCodes.STATUS_ACTIVE.equals(row.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Secret ref is not active");
        return row;
    }

    private Set<String> materialPresence(List<String> refIds) {
        if (refIds == null || refIds.isEmpty()) return Set.of();
        return Set.copyOf(
                dsl.select(Tables.FW_SECRET_MATERIAL.REF_ID)
                        .from(Tables.FW_SECRET_MATERIAL)
                        .where(Tables.FW_SECRET_MATERIAL.REF_ID.in(refIds))
                        .fetch(Tables.FW_SECRET_MATERIAL.REF_ID));
    }

    private static SecretRefView toView(FwSecretRefRecord row, boolean hasMaterial) {
        return new SecretRefView(
                row.getRefId(),
                row.getRefKind(),
                row.getUsageType(),
                row.getProvider(),
                row.getProviderRef(),
                row.getOwnerAppCode(),
                row.getStatus(),
                row.getRemark(),
                row.getRevision(),
                hasMaterial,
                row.getCreatedAt(),
                row.getUpdatedAt());
    }

    private static String normalizeProviderRef(String provider, String providerRef, String handle) {
        if (SecretCodes.PROVIDER_ENV.equals(provider)) {
            if (providerRef == null || providerRef.isBlank())
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "providerRef (env var name) is required for ENV secrets");
            String name = providerRef.trim();
            if (!name.matches("^[A-Z][A-Z0-9_]{0,127}$"))
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "providerRef must be an uppercase env var name");
            return name;
        }
        if (providerRef == null || providerRef.isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "providerRef is required for MANAGED secrets");
        String ref = providerRef.trim();
        String expected = "managed://" + handle;
        if (!expected.equals(ref))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "MANAGED providerRef must equal managed://<secretRef>");
        return ref;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record SecretRefView(
            String secretRef,
            String refKind,
            String usageType,
            String provider,
            String providerRef,
            String ownerAppCode,
            String status,
            String remark,
            long revision,
            boolean hasMaterial,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    public record SecretRefPage(List<SecretRefView> items) {
        public SecretRefPage {
            items = List.copyOf(items);
        }
    }

    /** 不含密钥材料；仅暴露版本标签与待重加密计数。 */
    public record KeyRingStatus(
            String activeKeyVersion,
            List<String> knownKeyVersions,
            long materialsPendingReencrypt) {
        public KeyRingStatus {
            knownKeyVersions = List.copyOf(knownKeyVersions);
        }
    }

    public record ReencryptResult(
            String activeKeyVersion,
            List<String> knownKeyVersions,
            int scanned,
            int alreadyActive,
            int reencrypted,
            int failed) {
        public ReencryptResult {
            knownKeyVersions = List.copyOf(knownKeyVersions);
        }
    }
}
