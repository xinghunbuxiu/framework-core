package io.framework.core.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.storage.StorageObjectAccess;
import io.framework.core.integration.FirstPartyConnectorContributionLifecycle;
import io.framework.core.integration.IntegrationConnectionService;
import org.jooq.Condition;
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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.jooq.impl.DSL.currentOffsetDateTime;

/**
 * 存储 Host 薄层：provider/object 元数据 + LOCAL/S3 blob I/O + 生命周期
 * （ADR-0039/0041/0139/0160/0161/0167）。
 */
@Service
public class StorageObjectService implements StorageObjectAccess {
    private static final Pattern ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");
    private static final ObjectMapper CONFIG_MAPPER = new ObjectMapper();

    private static final Table<?> PROVIDER = DSL.table(DSL.name("fw_plugin_storage_provider"));
    private static final Table<?> OBJECT = DSL.table(DSL.name("fw_plugin_storage_object"));

    private static final Field<String> P_ID = DSL.field(DSL.name("provider_id"), String.class);
    private static final Field<String> P_DISPLAY = DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> P_TYPE = DSL.field(DSL.name("provider_type"), String.class);
    private static final Field<String> P_ENDPOINT = DSL.field(DSL.name("endpoint"), String.class);
    private static final Field<String> P_REGION = DSL.field(DSL.name("region"), String.class);
    private static final Field<String> P_BUCKET = DSL.field(DSL.name("bucket_name"), String.class);
    private static final Field<String> P_PREFIX = DSL.field(DSL.name("prefix"), String.class);
    private static final Field<String> P_DOMAIN = DSL.field(DSL.name("domain"), String.class);
    private static final Field<String> P_SECRET = DSL.field(DSL.name("credential_secret_ref"), String.class);
    private static final Field<String> P_CONNECTION = DSL.field(DSL.name("connection_id"), String.class);
    private static final Field<String> P_OWNER = DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<Boolean> P_DEFAULT = DSL.field(DSL.name("is_default"), Boolean.class);
    private static final Field<String> P_STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> P_REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> P_CREATED =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> P_UPDATED =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Field<String> O_ID = DSL.field(DSL.name("object_id"), String.class);
    private static final Field<String> O_PROVIDER = DSL.field(DSL.name("provider_id"), String.class);
    private static final Field<String> O_DISPLAY = DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> O_CTYPE = DSL.field(DSL.name("content_type"), String.class);
    private static final Field<Long> O_SIZE = DSL.field(DSL.name("size_bytes"), Long.class);
    private static final Field<String> O_SHA = DSL.field(DSL.name("content_sha256"), String.class);
    private static final Field<String> O_KEY = DSL.field(DSL.name("storage_key"), String.class);
    private static final Field<String> O_OWNER = DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<String> O_STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> O_REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> O_CREATED =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> O_UPDATED =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> O_EXPIRES =
        DSL.field(DSL.name("expires_at"), OffsetDateTime.class);

    private final DSLContext dsl;
    private final IntegrationConnectionService connections;
    private final Path blobRoot;

    public StorageObjectService(
        DSLContext dsl,
        IntegrationConnectionService connections,
        @Value("${framework.storage.blob-root:${java.io.tmpdir}/framework-storage-blobs}") String blobRoot
    ) {
        this.dsl = dsl;
        this.connections = Objects.requireNonNull(connections, "connections");
        this.blobRoot = Path.of(blobRoot).toAbsolutePath().normalize();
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
        boolean makeDefault
    ) {
        String id = requireId(providerId, "providerId");
        String name = requireDisplayName(displayName);
        String type = requireProviderType(providerType);
        String owner = requireOwnerAppCode(ownerAppCode);
        assertLocalProviderIdAllowed(id, owner);
        String secret = optionalText(credentialSecretRef, 200, "credentialSecretRef");
        String connection = optionalText(connectionId, 128, "connectionId");
        validateCredentialBinding(type, secret, connection);
        String resolvedEndpoint = optionalText(endpoint, 500, "endpoint");
        String resolvedRegion = optionalText(region, 128, "region");
        if (TYPE_S3.equals(type) && connection != null) {
            IntegrationConnectionAccess.Connection bound = requireOwnedS3CompatibleConnection(connection, owner);
            if (resolvedEndpoint == null)
                resolvedEndpoint = configText(bound.configJson(), "endpoint");
            if (resolvedRegion == null)
                resolvedRegion = configText(bound.configJson(), "region");
        }
        if (TYPE_S3.equals(type) && resolvedEndpoint == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "S3 provider requires endpoint");
        if (TYPE_S3.equals(type) && (bucketName == null || bucketName.isBlank()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "S3 provider requires bucketName");

        if (dsl.fetchExists(dsl.selectOne().from(PROVIDER)
            .where(P_ID.eq(id).and(P_OWNER.eq(owner)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Provider already exists");

        if (makeDefault)
            clearDefaultFlags(owner);

        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(PROVIDER)
            .set(P_ID, id)
            .set(P_DISPLAY, name)
            .set(P_TYPE, type)
            .set(P_ENDPOINT, resolvedEndpoint)
            .set(P_REGION, resolvedRegion)
            .set(P_BUCKET, optionalText(bucketName, 200, "bucketName"))
            .set(P_PREFIX, optionalText(prefix, 200, "prefix"))
            .set(P_DOMAIN, optionalText(domain, 500, "domain"))
            .set(P_SECRET, secret)
            .set(P_CONNECTION, connection)
            .set(P_OWNER, owner)
            .set(P_DEFAULT, makeDefault)
            .set(P_STATUS, StorageCodes.STATUS_ACTIVE)
            .set(P_REVISION, 1L)
            .set(P_CREATED, now)
            .set(P_UPDATED, now)
            .execute();
        return findActiveProvider(id, owner).orElseThrow();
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
        long expectedRevision
    ) {
        String id = requireId(providerId, "providerId");
        String owner = requireOwnerAppCode(ownerAppCode);
        Provider current = requireActiveProviderForUpdate(id, expectedRevision, owner);
        String name = requireDisplayName(displayName);
        String secret = credentialSecretRef == null
            ? current.credentialSecretRef()
            : optionalText(credentialSecretRef, 200, "credentialSecretRef");
        String connection = connectionId == null
            ? current.connectionId()
            : optionalText(connectionId, 128, "connectionId");
        // Explicit empty string clears the binding field when the other is being set.
        if (credentialSecretRef != null && credentialSecretRef.isBlank())
            secret = null;
        if (connectionId != null && connectionId.isBlank())
            connection = null;
        validateCredentialBinding(current.providerType(), secret, connection);
        String resolvedEndpoint = firstNonBlank(optionalText(endpoint, 500, "endpoint"), current.endpoint());
        String resolvedRegion = firstNonBlank(optionalText(region, 128, "region"), current.region());
        if (TYPE_S3.equals(current.providerType()) && connection != null) {
            IntegrationConnectionAccess.Connection bound =
                requireOwnedS3CompatibleConnection(connection, current.ownerAppCode());
            resolvedEndpoint = firstNonBlank(resolvedEndpoint, configText(bound.configJson(), "endpoint"));
            resolvedRegion = firstNonBlank(resolvedRegion, configText(bound.configJson(), "region"));
        }
        if (TYPE_S3.equals(current.providerType()) && resolvedEndpoint == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "S3 provider requires endpoint");
        String resolvedBucket = firstNonBlank(optionalText(bucketName, 200, "bucketName"), current.bucketName());
        if (TYPE_S3.equals(current.providerType()) && resolvedBucket == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "S3 provider requires bucketName");

        int updated = dsl.update(PROVIDER)
            .set(P_DISPLAY, name)
            .set(P_ENDPOINT, resolvedEndpoint)
            .set(P_REGION, resolvedRegion)
            .set(P_BUCKET, resolvedBucket)
            .set(P_PREFIX, optionalText(prefix != null ? prefix : current.prefix(), 200, "prefix"))
            .set(P_DOMAIN, optionalText(domain != null ? domain : current.domain(), 500, "domain"))
            .set(P_SECRET, secret)
            .set(P_CONNECTION, connection)
            .set(P_REVISION, expectedRevision + 1)
            .set(P_UPDATED, currentOffsetDateTime())
            .where(P_ID.eq(id)
                .and(P_OWNER.eq(owner))
                .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                .and(P_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Provider revision conflict");
        return findActiveProvider(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Provider disableProvider(String providerId, long expectedRevision, String ownerAppCode) {
        String id = requireId(providerId, "providerId");
        String owner = requireOwnerAppCode(ownerAppCode);
        if (StorageCodes.DEFAULT_LOCAL_PROVIDER_ID.equals(id))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Default local provider cannot be disabled");
        requireActiveProviderForUpdate(id, expectedRevision, owner);
        int updated = dsl.update(PROVIDER)
            .set(P_STATUS, StorageCodes.STATUS_DISABLED)
            .set(P_DEFAULT, false)
            .set(P_REVISION, expectedRevision + 1)
            .set(P_UPDATED, currentOffsetDateTime())
            .where(P_ID.eq(id)
                .and(P_OWNER.eq(owner))
                .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                .and(P_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Provider revision conflict");
        Record row = dsl.selectFrom(PROVIDER)
            .where(P_ID.eq(id).and(P_OWNER.eq(owner)))
            .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Provider not found");
        return toProvider(row);
    }

    @Override
    @Transactional
    public Provider setDefaultProvider(String providerId, long expectedRevision, String ownerAppCode) {
        String id = requireId(providerId, "providerId");
        String owner = requireOwnerAppCode(ownerAppCode);
        Provider current = requireActiveProviderForUpdate(id, expectedRevision, owner);
        clearDefaultFlags(current.ownerAppCode());
        int updated = dsl.update(PROVIDER)
            .set(P_DEFAULT, true)
            .set(P_REVISION, expectedRevision + 1)
            .set(P_UPDATED, currentOffsetDateTime())
            .where(P_ID.eq(id)
                .and(P_OWNER.eq(owner))
                .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                .and(P_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Provider revision conflict");
        return findActiveProvider(id, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Provider> findActiveProvider(String providerId) {
        String id = requireId(providerId, "providerId");
        // ADR-0164: providerId is APP-local; id-only is ambiguous when multiple owners share the name.
        var rows = dsl.selectFrom(PROVIDER)
            .where(P_ID.eq(id).and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE)))
            .fetch(this::toProvider);
        if (rows.size() != 1)
            return Optional.empty();
        return Optional.of(rows.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Provider> findActiveProvider(String providerId, String ownerAppCode) {
        String id = requireId(providerId, "providerId");
        String owner = requireOwnerAppCode(ownerAppCode);
        Record row = dsl.selectFrom(PROVIDER)
            .where(P_ID.eq(id)
                .and(P_OWNER.eq(owner))
                .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE)))
            .fetchOne();
        return Optional.ofNullable(row).map(this::toProvider);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Provider> findDefaultProvider() {
        Record row = dsl.selectFrom(PROVIDER)
            .where(P_DEFAULT.eq(true)
                .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                .and(P_OWNER.isNull()))
            .fetchOne();
        if (row != null)
            return Optional.of(toProvider(row));
        // Fallback: legacy seed row may still be the only default.
        row = dsl.selectFrom(PROVIDER)
            .where(P_DEFAULT.eq(true).and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE)))
            .orderBy(P_ID.asc())
            .limit(1)
            .fetchOne();
        return Optional.ofNullable(row).map(this::toProvider);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Provider> findDefaultProvider(String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Record row = dsl.selectFrom(PROVIDER)
            .where(P_DEFAULT.eq(true)
                .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                .and(P_OWNER.eq(owner)))
            .fetchOne();
        return Optional.ofNullable(row).map(this::toProvider);
    }

    @Override
    @Transactional
    public Provider ensureDefaultLocalProvider(String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Optional<Provider> existing = findDefaultProvider(owner);
        if (existing.isPresent())
            return existing.get();
        String providerId = "storage.local." + owner;
        Optional<Provider> byId = findActiveProvider(providerId, owner);
        if (byId.isPresent()) {
            Provider current = byId.get();
            if (current.isDefault())
                return current;
            return setDefaultProvider(current.providerId(), current.revision(), owner);
        }
        try {
            return createProvider(
                providerId,
                "Local store for " + owner,
                TYPE_LOCAL,
                null,
                null,
                null,
                "apps/" + owner + "/",
                null,
                null,
                null,
                owner,
                true);
        } catch (ResponseStatusException exception) {
            // Concurrent ensure: peer won insert / default unique index.
            if (exception.getStatusCode() == HttpStatus.CONFLICT) {
                return findDefaultProvider(owner)
                    .or(() -> findActiveProvider(providerId, owner))
                    .orElseThrow(() -> exception);
            }
            throw exception;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<Provider> listActiveProviders() {
        return listActiveProviders(null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Provider> listActiveProviders(String ownerAppCode) {
        Condition condition = P_STATUS.eq(StorageCodes.STATUS_ACTIVE);
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null)
            condition = condition.and(P_OWNER.eq(ownerFilter));
        return dsl.selectFrom(PROVIDER)
            .where(condition)
            .orderBy(P_ID.asc())
            .fetch(this::toProvider);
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
        byte[] content
    ) {
        String id = requireId(objectId, "objectId");
        if (content == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "content is required");
        if (content.length > StorageCodes.MAX_PUT_BYTES)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "content exceeds max put size");
        String owner = requireOwnerAppCode(ownerAppCode);
        Provider provider = effectiveForIo(resolveProviderForOwner(providerId, owner));
        String name = requireDisplayName(displayName);
        String type = requireContentType(contentType);
        String sha = sha256(content);
        String key = storageKey(provider, sha);

        if (objectExistsForOwner(id, owner))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object already exists");

        if (TYPE_LOCAL.equals(provider.providerType()))
            writeLocalBlob(key, content);
        else
            S3CompatibleBlobStore.put(provider, credentials, key, type, content);

        return insertObjectMeta(id, provider.providerId(), name, type, content.length, sha, key, owner);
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
        int expireSeconds
    ) {
        String id = requireId(objectId, "objectId");
        requireDisplayName(displayName);
        String type = requireContentType(contentType);
        String owner = requireOwnerAppCode(ownerAppCode);
        Provider provider = effectiveForIo(resolveProviderForOwner(providerId, owner));
        if (!TYPE_S3.equals(provider.providerType()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "presign requires S3 provider");
        if (objectExistsForOwner(id, owner))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object already exists");
        int expire = normalizeExpire(expireSeconds);
        Instant now = Instant.now();
        String key = storageKey(provider, id + "-" + now.toEpochMilli());
        String url = S3CompatibleBlobStore.presignPut(provider, credentials, key, type, expire);
        OffsetDateTime expiresAt = OffsetDateTime.ofInstant(now.plusSeconds(expire), java.time.ZoneOffset.UTC);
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
        return new Presign(url, "PUT", id, provider.providerId(), key, now.getEpochSecond() + expire);
    }

    @Override
    @Transactional(readOnly = true)
    public Presign presignGet(
        String objectId,
        String ownerAppCode,
        S3Credentials credentials,
        int expireSeconds
    ) {
        String owner = requireOwnerAppCode(ownerAppCode);
        String id = requireId(objectId, "objectId");
        Record row = requireActiveObjectRowOwned(id, owner);
        Provider provider = effectiveForIo(findActiveProvider(row.get(O_PROVIDER), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "providerId not found or inactive")));
        if (!TYPE_S3.equals(provider.providerType()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "presign requires S3 provider");
        int expire = normalizeExpire(expireSeconds);
        String url = S3CompatibleBlobStore.presignGet(provider, credentials, row.get(O_KEY), expire);
        return new Presign(url, "GET", id, provider.providerId(), row.get(O_KEY),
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
        String contentSha256
    ) {
        String id = requireId(objectId, "objectId");
        String owner = requireOwnerAppCode(ownerAppCode);
        Provider provider = resolveProviderForOwner(providerId, owner);
        if (!TYPE_S3.equals(provider.providerType()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "confirmPresignedPut requires S3");
        if (storageKey == null || storageKey.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "storageKey is required");
        String key = storageKey.trim();
        if (sizeBytes < 0 || sizeBytes > StorageCodes.MAX_PUT_BYTES)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "sizeBytes is invalid");
        if (contentSha256 == null || !contentSha256.matches("^[a-f0-9]{64}$"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "contentSha256 is invalid");
        Record pending = dsl.selectFrom(OBJECT)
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
        int updated = dsl.update(OBJECT)
            .set(O_DISPLAY, requireDisplayName(displayName))
            .set(O_CTYPE, requireContentType(contentType))
            .set(O_SIZE, sizeBytes)
            .set(O_SHA, contentSha256)
            .set(O_STATUS, StorageCodes.STATUS_ACTIVE)
            .setNull(O_EXPIRES)
            .set(O_REVISION, pending.get(O_REVISION) + 1)
            .set(O_UPDATED, currentOffsetDateTime())
            .where(O_ID.eq(id)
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
        Record row = dsl.selectFrom(OBJECT)
            .where(O_ID.eq(id)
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
        S3Credentials credentials
    ) {
        String owner = requireOwnerAppCode(ownerAppCode);
        String id = requireId(objectId, "objectId");
        if (expectedRevision < 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record row = dsl.selectFrom(OBJECT)
            .where(O_ID.eq(id).and(O_OWNER.eq(owner)))
            .forUpdate()
            .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Object not found");
        if (StorageCodes.STATUS_DISABLED.equals(row.get(O_STATUS)))
            return toMeta(row);
        if (!StorageCodes.STATUS_ACTIVE.equals(row.get(O_STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object is not active");
        if (row.get(O_REVISION) == null || row.get(O_REVISION) != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object revision conflict");
        String key = row.get(O_KEY);
        String providerId = row.get(O_PROVIDER);
        int updated = dsl.update(OBJECT)
            .set(O_STATUS, StorageCodes.STATUS_DISABLED)
            .set(O_REVISION, expectedRevision + 1)
            .set(O_UPDATED, currentOffsetDateTime())
            .where(O_ID.eq(id)
                .and(O_OWNER.eq(owner))
                .and(O_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                .and(O_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Object revision conflict");
        purgeBlobIfUnreferenced(providerId, owner, key, credentials);
        Record next = dsl.selectFrom(OBJECT)
            .where(O_ID.eq(id).and(O_OWNER.eq(owner)))
            .fetchOne();
        if (next == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Object not found");
        return toMeta(next);
    }

    @Override
    @Transactional
    public int purgeExpiredPending(S3Credentials credentials) {
        OffsetDateTime now = OffsetDateTime.now(java.time.ZoneOffset.UTC);
        var expired = dsl.selectFrom(OBJECT)
            .where(O_STATUS.eq(StorageCodes.STATUS_PENDING)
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
            int deleted = dsl.deleteFrom(OBJECT)
                .where(O_ID.eq(id)
                    .and(O_OWNER.eq(owner))
                    .and(O_STATUS.eq(StorageCodes.STATUS_PENDING)))
                .execute();
            if (deleted != 1)
                continue;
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
        Provider provider = effectiveForIo(findActiveProvider(row.get(O_PROVIDER), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "providerId not found or inactive")));
        String key = row.get(O_KEY);
        if (TYPE_LOCAL.equals(provider.providerType()))
            return readLocalBlob(key);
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
        String owner
    ) {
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

    /**
     * Resolve provider for an owning App (ADR-0161). Blank id → per-APP LOCAL default.
     * Explicit id must be ACTIVE and owned by {@code ownerAppCode}.
     */
    private Provider resolveProviderForOwner(String providerId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        if (providerId == null || providerId.isBlank())
            return ensureDefaultLocalProvider(owner);
        // Missing and wrong-owner must be indistinguishable (no existence oracle).
        return findActiveProvider(providerId, owner).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "providerId not found or inactive"));
    }

    private void clearDefaultFlags(String ownerAppCode) {
        Condition ownerMatch = ownerAppCode == null || ownerAppCode.isBlank()
            ? P_OWNER.isNull()
            : P_OWNER.eq(ownerAppCode.trim());
        dsl.update(PROVIDER)
            .set(P_DEFAULT, false)
            .set(P_UPDATED, currentOffsetDateTime())
            .where(P_DEFAULT.eq(true).and(ownerMatch))
            .execute();
    }

    private Provider requireActiveProviderForUpdate(String id, long expectedRevision, String ownerAppCode) {
        if (expectedRevision < 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        // ADR-0164: lock by (owner, provider_id); id-only is ambiguous across Apps.
        Record row = dsl.selectFrom(PROVIDER)
            .where(P_ID.eq(id).and(P_OWNER.eq(ownerAppCode)))
            .forUpdate()
            .fetchOne();
        // Ownership before status/revision so foreign ids cannot be probed via 409.
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Provider not found");
        if (!StorageCodes.STATUS_ACTIVE.equals(row.get(P_STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Provider is not active");
        if (row.get(P_REVISION) == null || row.get(P_REVISION) != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Provider revision conflict");
        return toProvider(row);
    }

    private Record requireActiveObjectRowOwned(String id, String ownerAppCode) {
        Record row = dsl.selectFrom(OBJECT)
            .where(O_ID.eq(id)
                .and(O_OWNER.eq(ownerAppCode))
                .and(O_STATUS.eq(StorageCodes.STATUS_ACTIVE)))
            .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Object not found");
        return row;
    }

    /** ADR-0162: conflict only within the owning App. */
    private boolean objectExistsForOwner(String objectId, String ownerAppCode) {
        return dsl.fetchExists(dsl.selectOne().from(OBJECT)
            .where(O_ID.eq(objectId).and(O_OWNER.eq(ownerAppCode))));
    }

    /**
     * {@code storage.local.<appCode>} is reserved for that App's lazy default;
     * {@code storage.local.default} is platform legacy and not creatable via SPI.
     */
    private static void assertLocalProviderIdAllowed(String providerId, String ownerAppCode) {
        if (!providerId.startsWith("storage.local."))
            return;
        if (StorageCodes.DEFAULT_LOCAL_PROVIDER_ID.equals(providerId))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Legacy default local provider id is reserved");
        String expected = "storage.local." + ownerAppCode;
        if (!expected.equals(providerId))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Reserved local provider id must be storage.local.<ownerAppCode>");
    }

    private void purgeBlobIfUnreferenced(
        String providerId,
        String ownerAppCode,
        String storageKey,
        S3Credentials credentials
    ) {
        if (storageKey == null || storageKey.isBlank())
            return;
        boolean stillReferenced = dsl.fetchExists(dsl.selectOne().from(OBJECT)
            .where(O_KEY.eq(storageKey)
                .and(O_STATUS.in(StorageCodes.STATUS_ACTIVE, StorageCodes.STATUS_PENDING))));
        if (stillReferenced)
            return;
        if (ownerAppCode == null || ownerAppCode.isBlank() || providerId == null || providerId.isBlank())
            return;
        Record providerRow = dsl.selectFrom(PROVIDER)
            .where(P_ID.eq(providerId).and(P_OWNER.eq(ownerAppCode)))
            .fetchOne();
        if (providerRow == null)
            return;
        Provider provider = effectiveForIo(toProvider(providerRow));
        if (TYPE_LOCAL.equals(provider.providerType())) {
            deleteLocalBlob(storageKey);
            return;
        }
        if (TYPE_S3.equals(provider.providerType()) && credentials != null)
            S3CompatibleBlobStore.delete(provider, credentials, storageKey);
    }

    private void writeLocalBlob(String key, byte[] content) {
        Path path = blobRoot.resolve(key).normalize();
        if (!path.startsWith(blobRoot))
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Invalid storage key");
        try {
            Files.createDirectories(path.getParent());
            if (!Files.exists(path))
                Files.write(path, content);
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                "Failed to write object material", exception);
        }
    }

    private byte[] readLocalBlob(String key) {
        Path path = blobRoot.resolve(key).normalize();
        if (!path.startsWith(blobRoot))
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Invalid storage key");
        try {
            return Files.readAllBytes(path);
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                "Failed to read object material", exception);
        }
    }

    private void deleteLocalBlob(String key) {
        Path path = blobRoot.resolve(key).normalize();
        if (!path.startsWith(blobRoot))
            return;
        try {
            Files.deleteIfExists(path);
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                "Failed to delete object material", exception);
        }
    }

    /**
     * Physical keys are always under {@code apps/<ownerAppCode>/…} so two Apps cannot
     * collide in a shared bucket/root even when provider.prefix is blank or overlapping.
     */
    private String storageKey(Provider provider, String shaOrToken) {
        String owner = requireOwnerAppCode(provider.ownerAppCode());
        String ownerRoot = "apps/" + owner;
        String configured = provider.prefix() == null || provider.prefix().isBlank()
            ? ""
            : provider.prefix().trim().replaceAll("^/+|/+$", "");
        String base;
        if (configured.isEmpty())
            base = ownerRoot;
        else if (configured.equals(ownerRoot) || configured.startsWith(ownerRoot + "/"))
            base = configured;
        else
            base = ownerRoot + "/" + configured;
        base = base + "/";
        if (TYPE_LOCAL.equals(provider.providerType()))
            return base + shaOrToken.substring(0, Math.min(2, shaOrToken.length())) + "/" + shaOrToken;
        return base + shaOrToken;
    }

    private Provider toProvider(Record row) {
        Boolean def = row.get(P_DEFAULT);
        return new Provider(
            row.get(P_ID),
            row.get(P_DISPLAY),
            row.get(P_TYPE),
            row.get(P_ENDPOINT),
            row.get(P_REGION),
            row.get(P_BUCKET),
            row.get(P_PREFIX),
            row.get(P_DOMAIN),
            row.get(P_SECRET),
            row.get(P_CONNECTION),
            row.get(P_OWNER),
            def != null && def,
            row.get(P_STATUS),
            row.get(P_REVISION),
            row.get(P_CREATED),
            row.get(P_UPDATED));
    }

    /**
     * Overlay blank endpoint/region from bound Connection.configJson for S3 I/O (ADR-0160).
     */
    private Provider effectiveForIo(Provider provider) {
        if (provider == null || !TYPE_S3.equals(provider.providerType())
            || provider.connectionId() == null || provider.connectionId().isBlank())
            return provider;
        IntegrationConnectionAccess.Connection bound =
            requireOwnedS3CompatibleConnection(provider.connectionId(), provider.ownerAppCode());
        String endpoint = firstNonBlank(provider.endpoint(), configText(bound.configJson(), "endpoint"));
        String region = firstNonBlank(provider.region(), configText(bound.configJson(), "region"));
        if (endpoint == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "S3 provider endpoint missing on provider and connection configJson");
        return new Provider(
            provider.providerId(),
            provider.displayName(),
            provider.providerType(),
            endpoint,
            region,
            provider.bucketName(),
            provider.prefix(),
            provider.domain(),
            provider.credentialSecretRef(),
            provider.connectionId(),
            provider.ownerAppCode(),
            provider.isDefault(),
            provider.status(),
            provider.revision(),
            provider.createdAt(),
            provider.updatedAt());
    }

    /**
     * Missing / inactive / wrong-owner → identical NOT_FOUND; connector mismatch only after ownership.
     */
    private IntegrationConnectionAccess.Connection requireOwnedS3CompatibleConnection(
        String connectionId, String ownerAppCode
    ) {
        if (ownerAppCode == null || ownerAppCode.isBlank())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "connectionId not found");
        IntegrationConnectionAccess.Connection bound =
            connections.findActive(connectionId, ownerAppCode).orElse(null);
        if (bound == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "connectionId not found");
        if (!FirstPartyConnectorContributionLifecycle.CONNECTOR_S3_COMPATIBLE.equals(bound.connectorId()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "connectionId must use connector " + FirstPartyConnectorContributionLifecycle.CONNECTOR_S3_COMPATIBLE);
        return bound;
    }

    private static void validateCredentialBinding(String providerType, String secret, String connection) {
        if (TYPE_LOCAL.equals(providerType)) {
            if (secret != null)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "LOCAL provider must not set credentialSecretRef");
            if (connection != null)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "LOCAL provider must not set connectionId");
            return;
        }
        if (!TYPE_S3.equals(providerType))
            return;
        if (secret != null && connection != null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "S3 provider must not set both connectionId and credentialSecretRef");
        if (secret == null && connection == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "S3 provider requires connectionId or credentialSecretRef");
    }

    private static String configText(String configJson, String field) {
        if (configJson == null || configJson.isBlank())
            return null;
        try {
            JsonNode root = CONFIG_MAPPER.readTree(configJson);
            JsonNode node = root.get(field);
            if (node == null || node.isNull())
                return null;
            String value = node.asText();
            return value == null || value.isBlank() ? null : value.trim();
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "connection configJson is invalid", exception);
        }
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank())
            return primary.trim();
        if (fallback != null && !fallback.isBlank())
            return fallback.trim();
        return null;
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

    private static int normalizeExpire(int expireSeconds) {
        if (expireSeconds <= 0)
            return StorageCodes.DEFAULT_PRESIGN_SECONDS;
        if (expireSeconds > StorageCodes.MAX_PRESIGN_SECONDS)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expireSeconds too large");
        return expireSeconds;
    }

    private static String requireProviderType(String providerType) {
        if (providerType == null || providerType.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "providerType is required");
        String type = providerType.trim().toUpperCase(Locale.ROOT);
        if (!TYPE_LOCAL.equals(type) && !TYPE_S3.equals(type))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "providerType is invalid");
        return type;
    }

    private static String requireId(String value, String field) {
        if (value == null || value.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is required");
        String id = value.trim();
        if (!ID.matcher(id).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is invalid");
        return id;
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "displayName is required");
        String name = displayName.trim();
        if (name.length() > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "displayName is too long");
        return name;
    }

    private static String requireContentType(String contentType) {
        if (contentType == null || contentType.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "contentType is required");
        String type = contentType.trim().toLowerCase(Locale.ROOT);
        if (type.length() > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "contentType is too long");
        return type;
    }

    /** ADR-0167: AppScope 绑定时强制本 App；未绑定须显式 owner。 */
    private static String requireOwnerAppCode(String ownerAppCode) {
        try {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        } catch (AppScope.AppScopeRequiredException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        } catch (AppScope.AppScopeMismatchException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    private static String resolveOwnerFilter(String ownerAppCode) {
        if (AppScope.isBound())
            return requireOwnerAppCode(ownerAppCode);
        if (ownerAppCode == null || ownerAppCode.isBlank())
            return null;
        return ownerAppCode.trim();
    }

    private static String optionalText(String value, int max, String field) {
        if (value == null || value.isBlank()) return null;
        String text = value.trim();
        if (text.length() > max)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is too long");
        return text;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
