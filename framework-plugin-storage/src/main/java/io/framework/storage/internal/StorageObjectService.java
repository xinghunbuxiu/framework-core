package io.framework.storage.internal;

import static io.framework.storage.internal.StorageObjectRules.normalizeExpire;
import static io.framework.storage.internal.StorageObjectRules.requireContentType;
import static io.framework.storage.internal.StorageObjectRules.requireDisplayName;
import static io.framework.storage.internal.StorageObjectRules.requireId;
import static io.framework.storage.internal.StorageObjectRules.requireOwnerAppCode;
import static io.framework.storage.internal.StorageObjectRules.sha256;
import static io.framework.storage.internal.StorageProviderStore.PROVIDER;
import static io.framework.storage.internal.StorageProviderStore.P_ID;
import static io.framework.storage.internal.StorageProviderStore.P_OWNER;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.storage.StorageObjectAccess;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 存储对象与 LOCAL/S3 内容生命周期的公开事务入口；Provider 配置由插件内的 StorageProviderStore 管理。 */
@Service
public class StorageObjectService implements StorageObjectAccess {

    private static final Table<?> OBJECT = DSL.table(DSL.name("fw_plugin_storage_object"));

    private static final Field<String> O_ID = DSL.field(DSL.name("object_id"), String.class);

    private static final Field<String> O_PROVIDER =
            DSL.field(DSL.name("provider_id"), String.class);

    private static final Field<String> O_DISPLAY =
            DSL.field(DSL.name("display_name"), String.class);

    private static final Field<String> O_CTYPE = DSL.field(DSL.name("content_type"), String.class);

    private static final Field<Long> O_SIZE = DSL.field(DSL.name("size_bytes"), Long.class);

    private static final Field<String> O_SHA = DSL.field(DSL.name("content_sha256"), String.class);

    private static final Field<String> O_KEY = DSL.field(DSL.name("storage_key"), String.class);

    private static final Field<String> O_OWNER =
            DSL.field(DSL.name("owner_app_code"), String.class);

    private static final Field<String> O_STATUS = DSL.field(DSL.name("status"), String.class);

    private static final Field<Long> O_REVISION = DSL.field(DSL.name("revision"), Long.class);

    private static final Field<OffsetDateTime> O_CREATED =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);

    private static final Field<OffsetDateTime> O_UPDATED =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Field<OffsetDateTime> O_EXPIRES =
            DSL.field(DSL.name("expires_at"), OffsetDateTime.class);

    private final DSLContext dsl;

    private final io.framework.api.plugin.PluginRuntimeAccess connections;

    private final LocalStorageBlobStore localBlobs;

    public StorageObjectService(
            DSLContext dsl,
            io.framework.api.plugin.PluginRuntimeAccess connections,
            @Value("${framework.storage.blob-root:${java.io.tmpdir}/framework-storage-blobs}")
                    String blobRoot) {
        this.dsl = dsl;
        this.connections = Objects.requireNonNull(connections, "connections");
        this.localBlobs = new LocalStorageBlobStore(blobRoot);
        this.providers = new StorageProviderStore(dsl, connections);
    }

    @Override
    @Transactional
    public Provider createProvider(
            String providerId,
            String displayName,
            String providerType,
            String endpoint,
            String region,
            String bucketName,
            String prefix,
            String domain,
            String credentialSecretRef,
            String connectionId,
            String ownerAppCode,
            boolean makeDefault) {
        return providers.createProvider(
                providerId,
                displayName,
                providerType,
                endpoint,
                region,
                bucketName,
                prefix,
                domain,
                credentialSecretRef,
                connectionId,
                ownerAppCode,
                makeDefault);
    }

    @Override
    @Transactional
    public Provider updateProvider(
            String providerId,
            String displayName,
            String endpoint,
            String region,
            String bucketName,
            String prefix,
            String domain,
            String credentialSecretRef,
            String connectionId,
            String ownerAppCode,
            long expectedRevision) {
        return providers.updateProvider(
                providerId,
                displayName,
                endpoint,
                region,
                bucketName,
                prefix,
                domain,
                credentialSecretRef,
                connectionId,
                ownerAppCode,
                expectedRevision);
    }

    @Override
    @Transactional
    public Provider disableProvider(String providerId, long expectedRevision, String ownerAppCode) {
        return providers.disableProvider(providerId, expectedRevision, ownerAppCode);
    }

    @Override
    @Transactional
    public Provider setDefaultProvider(
            String providerId, long expectedRevision, String ownerAppCode) {
        return providers.setDefaultProvider(providerId, expectedRevision, ownerAppCode);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Provider> findActiveProvider(String providerId) {
        return providers.findActiveProvider(providerId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Provider> findActiveProvider(String providerId, String ownerAppCode) {
        return providers.findActiveProvider(providerId, ownerAppCode);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Provider> findDefaultProvider() {
        return providers.findDefaultProvider();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Provider> findDefaultProvider(String ownerAppCode) {
        return providers.findDefaultProvider(ownerAppCode);
    }

    @Override
    @Transactional
    public Provider ensureDefaultLocalProvider(String ownerAppCode) {
        return providers.ensureDefaultLocalProvider(ownerAppCode);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Provider> listActiveProviders() {
        return providers.listActiveProviders();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Provider> listActiveProviders(String ownerAppCode) {
        return providers.listActiveProviders(ownerAppCode);
    }

    @Override
    @Transactional
    public ObjectMeta put(
            String objectId,
            String displayName,
            String contentType,
            String ownerAppCode,
            String providerId,
            S3Credentials credentials,
            byte[] content) {
        String id = requireId(objectId, "objectId");
        if (content == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "content is required");
        if (content.length > StorageCodes.MAX_PUT_BYTES)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "content exceeds max put size");
        String owner = requireOwnerAppCode(ownerAppCode);
        Provider provider =
                providers.effectiveForIo(providers.resolveProviderForOwner(providerId, owner));
        String name = requireDisplayName(displayName);
        String type = requireContentType(contentType);
        String sha = sha256(content);
        String key = storageKey(provider, sha);
        if (objectExistsForOwner(id, owner))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object already exists");
        if (TYPE_LOCAL.equals(provider.providerType())) localBlobs.write(key, content);
        else S3CompatibleBlobStore.put(provider, credentials, key, type, content);
        return insertObjectMeta(
                id, provider.providerId(), name, type, content.length, sha, key, owner);
    }

    @Override
    @Transactional
    public Presign presignPut(
            String objectId,
            String displayName,
            String contentType,
            String ownerAppCode,
            String providerId,
            S3Credentials credentials,
            int expireSeconds) {
        String id = requireId(objectId, "objectId");
        requireDisplayName(displayName);
        String type = requireContentType(contentType);
        String owner = requireOwnerAppCode(ownerAppCode);
        Provider provider =
                providers.effectiveForIo(providers.resolveProviderForOwner(providerId, owner));
        if (!TYPE_S3.equals(provider.providerType()))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "presign requires S3 provider");
        if (objectExistsForOwner(id, owner))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object already exists");
        int expire = normalizeExpire(expireSeconds);
        Instant now = Instant.now();
        String key = storageKey(provider, id + "-" + now.toEpochMilli());
        String url = S3CompatibleBlobStore.presignPut(provider, credentials, key, type, expire);
        OffsetDateTime expiresAt =
                OffsetDateTime.ofInstant(now.plusSeconds(expire), java.time.ZoneOffset.UTC);
        OffsetDateTime created = OffsetDateTime.ofInstant(now, java.time.ZoneOffset.UTC);
        dsl.insertInto(OBJECT)
                .set(O_ID, id)
                .set(O_PROVIDER, provider.providerId())
                .set(O_DISPLAY, requireDisplayName(displayName))
                .set(O_CTYPE, type)
                .set(O_SIZE, 0L)
                .set(O_SHA, StorageCodes.PENDING_SHA_PLACEHOLDER)
                .set(O_KEY, key)
                .set(O_OWNER, owner)
                .set(O_STATUS, StorageCodes.STATUS_PENDING)
                .set(O_REVISION, 1L)
                .set(O_CREATED, created)
                .set(O_UPDATED, created)
                .set(O_EXPIRES, expiresAt)
                .execute();
        return new Presign(
                url, "PUT", id, provider.providerId(), key, now.getEpochSecond() + expire);
    }

    @Override
    @Transactional(readOnly = true)
    public Presign presignGet(
            String objectId, String ownerAppCode, S3Credentials credentials, int expireSeconds) {
        String owner = requireOwnerAppCode(ownerAppCode);
        String id = requireId(objectId, "objectId");
        Record row = requireActiveObjectRowOwned(id, owner);
        Provider provider =
                providers.effectiveForIo(
                        findActiveProvider(row.get(O_PROVIDER), owner)
                                .orElseThrow(
                                        () ->
                                                new ResponseStatusException(
                                                        HttpStatus.NOT_FOUND,
                                                        "providerId not found or inactive")));
        if (!TYPE_S3.equals(provider.providerType()))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "presign requires S3 provider");
        int expire = normalizeExpire(expireSeconds);
        String url =
                S3CompatibleBlobStore.presignGet(provider, credentials, row.get(O_KEY), expire);
        return new Presign(
                url,
                "GET",
                id,
                provider.providerId(),
                row.get(O_KEY),
                Instant.now().getEpochSecond() + expire);
    }

    @Override
    @Transactional
    public ObjectMeta confirmPresignedPut(
            String objectId,
            String providerId,
            String displayName,
            String contentType,
            String ownerAppCode,
            String storageKey,
            long sizeBytes,
            String contentSha256) {
        String id = requireId(objectId, "objectId");
        String owner = requireOwnerAppCode(ownerAppCode);
        Provider provider = providers.resolveProviderForOwner(providerId, owner);
        if (!TYPE_S3.equals(provider.providerType()))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "confirmPresignedPut requires S3");
        if (storageKey == null || storageKey.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "storageKey is required");
        String key = storageKey.trim();
        if (sizeBytes < 0 || sizeBytes > StorageCodes.MAX_PUT_BYTES)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "sizeBytes is invalid");
        if (contentSha256 == null || !contentSha256.matches("^[a-f0-9]{64}$"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "contentSha256 is invalid");
        Record pending =
                dsl.selectFrom(OBJECT)
                        .where(O_ID.eq(id).and(O_OWNER.eq(owner)))
                        .forUpdate()
                        .fetchOne();
        if (pending == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pending object not found");
        if (!StorageCodes.STATUS_PENDING.equals(pending.get(O_STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object is not pending");
        if (!provider.providerId().equals(pending.get(O_PROVIDER)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "provider mismatch");
        if (!key.equals(pending.get(O_KEY)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "storageKey mismatch");
        OffsetDateTime expires = pending.get(O_EXPIRES);
        if (expires != null && expires.isBefore(OffsetDateTime.now(java.time.ZoneOffset.UTC)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "pending reservation expired");
        int updated =
                dsl.update(OBJECT)
                        .set(O_DISPLAY, requireDisplayName(displayName))
                        .set(O_CTYPE, requireContentType(contentType))
                        .set(O_SIZE, sizeBytes)
                        .set(O_SHA, contentSha256)
                        .set(O_STATUS, StorageCodes.STATUS_ACTIVE)
                        .setNull(O_EXPIRES)
                        .set(O_REVISION, pending.get(O_REVISION) + 1)
                        .set(O_UPDATED, currentOffsetDateTime())
                        .where(
                                O_ID.eq(id)
                                        .and(O_OWNER.eq(owner))
                                        .and(O_STATUS.eq(StorageCodes.STATUS_PENDING)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ObjectMeta> findActive(String objectId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        String id = requireId(objectId, "objectId");
        Record row =
                dsl.selectFrom(OBJECT)
                        .where(
                                O_ID.eq(id)
                                        .and(O_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                                        .and(O_OWNER.eq(owner)))
                        .fetchOne();
        return Optional.ofNullable(row).map(this::toMeta);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ObjectMeta> listActive(String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        return dsl.selectFrom(OBJECT)
                .where(O_STATUS.eq(StorageCodes.STATUS_ACTIVE).and(O_OWNER.eq(owner)))
                .orderBy(O_ID.asc())
                .fetch(this::toMeta);
    }

    @Override
    @Transactional
    public ObjectMeta disable(
            String objectId,
            long expectedRevision,
            String ownerAppCode,
            S3Credentials credentials) {
        String owner = requireOwnerAppCode(ownerAppCode);
        String id = requireId(objectId, "objectId");
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record row =
                dsl.selectFrom(OBJECT)
                        .where(O_ID.eq(id).and(O_OWNER.eq(owner)))
                        .forUpdate()
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Object not found");
        if (StorageCodes.STATUS_DISABLED.equals(row.get(O_STATUS))) return toMeta(row);
        if (!StorageCodes.STATUS_ACTIVE.equals(row.get(O_STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object is not active");
        if (row.get(O_REVISION) == null || row.get(O_REVISION) != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object revision conflict");
        String key = row.get(O_KEY);
        String providerId = row.get(O_PROVIDER);
        int updated =
                dsl.update(OBJECT)
                        .set(O_STATUS, StorageCodes.STATUS_DISABLED)
                        .set(O_REVISION, expectedRevision + 1)
                        .set(O_UPDATED, currentOffsetDateTime())
                        .where(
                                O_ID.eq(id)
                                        .and(O_OWNER.eq(owner))
                                        .and(O_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                                        .and(O_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object revision conflict");
        purgeBlobIfUnreferenced(providerId, owner, key, credentials);
        Record next = dsl.selectFrom(OBJECT).where(O_ID.eq(id).and(O_OWNER.eq(owner))).fetchOne();
        if (next == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Object not found");
        return toMeta(next);
    }

    @Override
    @Transactional
    public int purgeExpiredPending(S3Credentials credentials) {
        OffsetDateTime now = OffsetDateTime.now(java.time.ZoneOffset.UTC);
        var expired =
                dsl.selectFrom(OBJECT)
                        .where(
                                O_STATUS.eq(StorageCodes.STATUS_PENDING)
                                        .and(O_EXPIRES.isNotNull())
                                        .and(O_EXPIRES.lt(now)))
                        .orderBy(O_EXPIRES.asc())
                        .limit(100)
                        .fetch();
        int removed = 0;
        for (var row : expired) {
            String id = row.get(O_ID);
            String owner = row.get(O_OWNER);
            String key = row.get(O_KEY);
            String providerId = row.get(O_PROVIDER);
            int deleted =
                    dsl.deleteFrom(OBJECT)
                            .where(
                                    O_ID.eq(id)
                                            .and(O_OWNER.eq(owner))
                                            .and(O_STATUS.eq(StorageCodes.STATUS_PENDING)))
                            .execute();
            if (deleted != 1) continue;
            removed++;
            try {
                purgeBlobIfUnreferenced(providerId, owner, key, credentials);
            } catch (RuntimeException ignored) {
                // meta already removed; blob cleanup best-effort
            }
        }
        return removed;
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] openMaterial(String objectId, String ownerAppCode, S3Credentials credentials) {
        String owner = requireOwnerAppCode(ownerAppCode);
        String id = requireId(objectId, "objectId");
        Record row = requireActiveObjectRowOwned(id, owner);
        Provider provider =
                providers.effectiveForIo(
                        findActiveProvider(row.get(O_PROVIDER), owner)
                                .orElseThrow(
                                        () ->
                                                new ResponseStatusException(
                                                        HttpStatus.NOT_FOUND,
                                                        "providerId not found or inactive")));
        String key = row.get(O_KEY);
        if (TYPE_LOCAL.equals(provider.providerType())) return localBlobs.read(key);
        return S3CompatibleBlobStore.get(provider, credentials, key);
    }

    private ObjectMeta insertObjectMeta(
            String id,
            String providerId,
            String name,
            String type,
            long size,
            String sha,
            String key,
            String owner) {
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(OBJECT)
                .set(O_ID, id)
                .set(O_PROVIDER, providerId)
                .set(O_DISPLAY, name)
                .set(O_CTYPE, type)
                .set(O_SIZE, size)
                .set(O_SHA, sha)
                .set(O_KEY, key)
                .set(O_OWNER, owner)
                .set(O_STATUS, StorageCodes.STATUS_ACTIVE)
                .set(O_REVISION, 1L)
                .set(O_CREATED, now)
                .set(O_UPDATED, now)
                .setNull(O_EXPIRES)
                .execute();
        return findActive(id, owner).orElseThrow();
    }

    private Record requireActiveObjectRowOwned(String id, String ownerAppCode) {
        Record row =
                dsl.selectFrom(OBJECT)
                        .where(
                                O_ID.eq(id)
                                        .and(O_OWNER.eq(ownerAppCode))
                                        .and(O_STATUS.eq(StorageCodes.STATUS_ACTIVE)))
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Object not found");
        return row;
    }

    /** ADR-0162: conflict only within the owning App. */
    private boolean objectExistsForOwner(String objectId, String ownerAppCode) {
        return dsl.fetchExists(
                dsl.selectOne()
                        .from(OBJECT)
                        .where(O_ID.eq(objectId).and(O_OWNER.eq(ownerAppCode))));
    }

    private void purgeBlobIfUnreferenced(
            String providerId, String ownerAppCode, String storageKey, S3Credentials credentials) {
        if (storageKey == null || storageKey.isBlank()) return;
        boolean stillReferenced =
                dsl.fetchExists(
                        dsl.selectOne()
                                .from(OBJECT)
                                .where(
                                        O_KEY.eq(storageKey)
                                                .and(
                                                        O_STATUS.in(
                                                                StorageCodes.STATUS_ACTIVE,
                                                                StorageCodes.STATUS_PENDING))));
        if (stillReferenced) return;
        if (ownerAppCode == null
                || ownerAppCode.isBlank()
                || providerId == null
                || providerId.isBlank()) return;
        Record providerRow =
                dsl.selectFrom(PROVIDER)
                        .where(P_ID.eq(providerId).and(P_OWNER.eq(ownerAppCode)))
                        .fetchOne();
        if (providerRow == null) return;
        Provider provider = providers.effectiveForIo(providers.toProvider(providerRow));
        if (TYPE_LOCAL.equals(provider.providerType())) {
            localBlobs.delete(storageKey);
            return;
        }
        if (TYPE_S3.equals(provider.providerType()) && credentials != null)
            S3CompatibleBlobStore.delete(provider, credentials, storageKey);
    }

    /**
     * Physical keys are always under {@code apps/<ownerAppCode>/…} so two Apps cannot collide in a
     * shared bucket/root even when provider.prefix is blank or overlapping.
     */
    private String storageKey(Provider provider, String shaOrToken) {
        String owner = requireOwnerAppCode(provider.ownerAppCode());
        String ownerRoot = "apps/" + owner;
        String configured =
                provider.prefix() == null || provider.prefix().isBlank()
                        ? ""
                        : provider.prefix().trim().replaceAll("^/+|/+$", "");
        String base;
        if (configured.isEmpty()) base = ownerRoot;
        else if (configured.equals(ownerRoot) || configured.startsWith(ownerRoot + "/"))
            base = configured;
        else base = ownerRoot + "/" + configured;
        base = base + "/";
        if (TYPE_LOCAL.equals(provider.providerType()))
            return base
                    + shaOrToken.substring(0, Math.min(2, shaOrToken.length()))
                    + "/"
                    + shaOrToken;
        return base + shaOrToken;
    }

    private ObjectMeta toMeta(Record row) {
        return new ObjectMeta(
                row.get(O_ID),
                row.get(O_PROVIDER),
                row.get(O_DISPLAY),
                row.get(O_CTYPE),
                row.get(O_SIZE),
                row.get(O_SHA),
                row.get(O_OWNER),
                row.get(O_STATUS),
                row.get(O_REVISION),
                row.get(O_CREATED),
                row.get(O_UPDATED));
    }

    private final StorageProviderStore providers;
}
