package io.framework.storage.internal;

import static io.framework.api.storage.StorageObjectAccess.TYPE_LOCAL;
import static io.framework.api.storage.StorageObjectAccess.TYPE_S3;
import static io.framework.storage.internal.StorageObjectRules.configText;
import static io.framework.storage.internal.StorageObjectRules.firstNonBlank;
import static io.framework.storage.internal.StorageObjectRules.optionalText;
import static io.framework.storage.internal.StorageObjectRules.requireDisplayName;
import static io.framework.storage.internal.StorageObjectRules.requireId;
import static io.framework.storage.internal.StorageObjectRules.requireOwnerAppCode;
import static io.framework.storage.internal.StorageObjectRules.requireProviderType;
import static io.framework.storage.internal.StorageObjectRules.resolveOwnerFilter;
import static io.framework.storage.internal.StorageObjectRules.validateCredentialBinding;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.integration.IntegrationConnectionLookup;
import io.framework.api.storage.StorageObjectAccess.Provider;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Owns provider configuration, default selection and owner-bound connection resolution. The public
 * storage service supplies the transaction boundary.
 */
final class StorageProviderStore {

    StorageProviderStore(DSLContext dsl, io.framework.api.plugin.PluginRuntimeAccess connections) {
        this.dsl = dsl;
        this.connections = connections;
    }

    static final String CONNECTOR_S3_COMPATIBLE = "s3.compatible";

    static final Table<?> PROVIDER = DSL.table(DSL.name("fw_plugin_storage_provider"));

    static final Field<String> P_ID = DSL.field(DSL.name("provider_id"), String.class);

    static final Field<String> P_DISPLAY = DSL.field(DSL.name("display_name"), String.class);

    static final Field<String> P_TYPE = DSL.field(DSL.name("provider_type"), String.class);

    static final Field<String> P_ENDPOINT = DSL.field(DSL.name("endpoint"), String.class);

    static final Field<String> P_REGION = DSL.field(DSL.name("region"), String.class);

    static final Field<String> P_BUCKET = DSL.field(DSL.name("bucket_name"), String.class);

    static final Field<String> P_PREFIX = DSL.field(DSL.name("prefix"), String.class);

    static final Field<String> P_DOMAIN = DSL.field(DSL.name("domain"), String.class);

    static final Field<String> P_SECRET =
            DSL.field(DSL.name("credential_secret_ref"), String.class);

    static final Field<String> P_CONNECTION = DSL.field(DSL.name("connection_id"), String.class);

    static final Field<String> P_OWNER = DSL.field(DSL.name("owner_app_code"), String.class);

    static final Field<Boolean> P_DEFAULT = DSL.field(DSL.name("is_default"), Boolean.class);

    static final Field<String> P_STATUS = DSL.field(DSL.name("status"), String.class);

    static final Field<Long> P_REVISION = DSL.field(DSL.name("revision"), Long.class);

    static final Field<OffsetDateTime> P_CREATED =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);

    static final Field<OffsetDateTime> P_UPDATED =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private final DSLContext dsl;

    private final io.framework.api.plugin.PluginRuntimeAccess connections;

    Provider createProvider(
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
            IntegrationConnectionLookup.ConnectionSnapshot bound =
                    requireOwnedS3CompatibleConnection(connection, owner);
            if (resolvedEndpoint == null)
                resolvedEndpoint = configText(bound.configJson(), "endpoint");
            if (resolvedRegion == null) resolvedRegion = configText(bound.configJson(), "region");
        }
        if (TYPE_S3.equals(type) && resolvedEndpoint == null)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "S3 provider requires endpoint");
        if (TYPE_S3.equals(type) && (bucketName == null || bucketName.isBlank()))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "S3 provider requires bucketName");
        if (dsl.fetchExists(
                dsl.selectOne().from(PROVIDER).where(P_ID.eq(id).and(P_OWNER.eq(owner)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Provider already exists");
        if (makeDefault) clearDefaultFlags(owner);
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

    Provider updateProvider(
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
        String id = requireId(providerId, "providerId");
        String owner = requireOwnerAppCode(ownerAppCode);
        Provider current = requireActiveProviderForUpdate(id, expectedRevision, owner);
        String name = requireDisplayName(displayName);
        String secret =
                credentialSecretRef == null
                        ? current.credentialSecretRef()
                        : optionalText(credentialSecretRef, 200, "credentialSecretRef");
        String connection =
                connectionId == null
                        ? current.connectionId()
                        : optionalText(connectionId, 128, "connectionId");
        // Explicit empty string clears the binding field when the other is being set.
        if (credentialSecretRef != null && credentialSecretRef.isBlank()) secret = null;
        if (connectionId != null && connectionId.isBlank()) connection = null;
        validateCredentialBinding(current.providerType(), secret, connection);
        String resolvedEndpoint =
                firstNonBlank(optionalText(endpoint, 500, "endpoint"), current.endpoint());
        String resolvedRegion =
                firstNonBlank(optionalText(region, 128, "region"), current.region());
        if (TYPE_S3.equals(current.providerType()) && connection != null) {
            IntegrationConnectionLookup.ConnectionSnapshot bound =
                    requireOwnedS3CompatibleConnection(connection, current.ownerAppCode());
            resolvedEndpoint =
                    firstNonBlank(resolvedEndpoint, configText(bound.configJson(), "endpoint"));
            resolvedRegion =
                    firstNonBlank(resolvedRegion, configText(bound.configJson(), "region"));
        }
        if (TYPE_S3.equals(current.providerType()) && resolvedEndpoint == null)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "S3 provider requires endpoint");
        String resolvedBucket =
                firstNonBlank(optionalText(bucketName, 200, "bucketName"), current.bucketName());
        if (TYPE_S3.equals(current.providerType()) && resolvedBucket == null)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "S3 provider requires bucketName");
        int updated =
                dsl.update(PROVIDER)
                        .set(P_DISPLAY, name)
                        .set(P_ENDPOINT, resolvedEndpoint)
                        .set(P_REGION, resolvedRegion)
                        .set(P_BUCKET, resolvedBucket)
                        .set(
                                P_PREFIX,
                                optionalText(
                                        prefix != null ? prefix : current.prefix(), 200, "prefix"))
                        .set(
                                P_DOMAIN,
                                optionalText(
                                        domain != null ? domain : current.domain(), 500, "domain"))
                        .set(P_SECRET, secret)
                        .set(P_CONNECTION, connection)
                        .set(P_REVISION, expectedRevision + 1)
                        .set(P_UPDATED, currentOffsetDateTime())
                        .where(
                                P_ID.eq(id)
                                        .and(P_OWNER.eq(owner))
                                        .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                                        .and(P_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Provider revision conflict");
        return findActiveProvider(id, owner).orElseThrow();
    }

    Provider disableProvider(String providerId, long expectedRevision, String ownerAppCode) {
        String id = requireId(providerId, "providerId");
        String owner = requireOwnerAppCode(ownerAppCode);
        if (StorageCodes.DEFAULT_LOCAL_PROVIDER_ID.equals(id))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Default local provider cannot be disabled");
        requireActiveProviderForUpdate(id, expectedRevision, owner);
        int updated =
                dsl.update(PROVIDER)
                        .set(P_STATUS, StorageCodes.STATUS_DISABLED)
                        .set(P_DEFAULT, false)
                        .set(P_REVISION, expectedRevision + 1)
                        .set(P_UPDATED, currentOffsetDateTime())
                        .where(
                                P_ID.eq(id)
                                        .and(P_OWNER.eq(owner))
                                        .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                                        .and(P_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Provider revision conflict");
        Record row = dsl.selectFrom(PROVIDER).where(P_ID.eq(id).and(P_OWNER.eq(owner))).fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Provider not found");
        return toProvider(row);
    }

    Provider setDefaultProvider(String providerId, long expectedRevision, String ownerAppCode) {
        String id = requireId(providerId, "providerId");
        String owner = requireOwnerAppCode(ownerAppCode);
        Provider current = requireActiveProviderForUpdate(id, expectedRevision, owner);
        clearDefaultFlags(current.ownerAppCode());
        int updated =
                dsl.update(PROVIDER)
                        .set(P_DEFAULT, true)
                        .set(P_REVISION, expectedRevision + 1)
                        .set(P_UPDATED, currentOffsetDateTime())
                        .where(
                                P_ID.eq(id)
                                        .and(P_OWNER.eq(owner))
                                        .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                                        .and(P_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Provider revision conflict");
        return findActiveProvider(id, owner).orElseThrow();
    }

    Optional<Provider> findActiveProvider(String providerId) {
        String id = requireId(providerId, "providerId");
        // ADR-0164: providerId is APP-local; id-only is ambiguous when multiple owners share the
        // name.
        var rows =
                dsl.selectFrom(PROVIDER)
                        .where(P_ID.eq(id).and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE)))
                        .fetch(this::toProvider);
        if (rows.size() != 1) return Optional.empty();
        return Optional.of(rows.get(0));
    }

    Optional<Provider> findActiveProvider(String providerId, String ownerAppCode) {
        String id = requireId(providerId, "providerId");
        String owner = requireOwnerAppCode(ownerAppCode);
        Record row =
                dsl.selectFrom(PROVIDER)
                        .where(
                                P_ID.eq(id)
                                        .and(P_OWNER.eq(owner))
                                        .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE)))
                        .fetchOne();
        return Optional.ofNullable(row).map(this::toProvider);
    }

    Optional<Provider> findDefaultProvider() {
        Record row =
                dsl.selectFrom(PROVIDER)
                        .where(
                                P_DEFAULT
                                        .eq(true)
                                        .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                                        .and(P_OWNER.isNull()))
                        .fetchOne();
        if (row != null) return Optional.of(toProvider(row));
        // Fallback: legacy seed row may still be the only default.
        row =
                dsl.selectFrom(PROVIDER)
                        .where(P_DEFAULT.eq(true).and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE)))
                        .orderBy(P_ID.asc())
                        .limit(1)
                        .fetchOne();
        return Optional.ofNullable(row).map(this::toProvider);
    }

    Optional<Provider> findDefaultProvider(String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Record row =
                dsl.selectFrom(PROVIDER)
                        .where(
                                P_DEFAULT
                                        .eq(true)
                                        .and(P_STATUS.eq(StorageCodes.STATUS_ACTIVE))
                                        .and(P_OWNER.eq(owner)))
                        .fetchOne();
        return Optional.ofNullable(row).map(this::toProvider);
    }

    Provider ensureDefaultLocalProvider(String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Optional<Provider> existing = findDefaultProvider(owner);
        if (existing.isPresent()) return existing.get();
        String providerId = "storage.local." + owner;
        Optional<Provider> byId = findActiveProvider(providerId, owner);
        if (byId.isPresent()) {
            Provider current = byId.get();
            if (current.isDefault()) return current;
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

    List<Provider> listActiveProviders() {
        return listActiveProviders(null);
    }

    List<Provider> listActiveProviders(String ownerAppCode) {
        Condition condition = P_STATUS.eq(StorageCodes.STATUS_ACTIVE);
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null) condition = condition.and(P_OWNER.eq(ownerFilter));
        return dsl.selectFrom(PROVIDER)
                .where(condition)
                .orderBy(P_ID.asc())
                .fetch(this::toProvider);
    }

    /**
     * Resolve provider for an owning App (ADR-0161). Blank id → per-APP LOCAL default. Explicit id
     * must be ACTIVE and owned by {@code ownerAppCode}.
     */
    Provider resolveProviderForOwner(String providerId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        if (providerId == null || providerId.isBlank()) return ensureDefaultLocalProvider(owner);
        // Missing and wrong-owner must be indistinguishable (no existence oracle).
        return findActiveProvider(providerId, owner)
                .orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.NOT_FOUND, "providerId not found or inactive"));
    }

    void clearDefaultFlags(String ownerAppCode) {
        Condition ownerMatch =
                ownerAppCode == null || ownerAppCode.isBlank()
                        ? P_OWNER.isNull()
                        : P_OWNER.eq(ownerAppCode.trim());
        dsl.update(PROVIDER)
                .set(P_DEFAULT, false)
                .set(P_UPDATED, currentOffsetDateTime())
                .where(P_DEFAULT.eq(true).and(ownerMatch))
                .execute();
    }

    Provider requireActiveProviderForUpdate(String id, long expectedRevision, String ownerAppCode) {
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        // ADR-0164: lock by (owner, provider_id); id-only is ambiguous across Apps.
        Record row =
                dsl.selectFrom(PROVIDER)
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

    /**
     * {@code storage.local.<appCode>} is reserved for that App's lazy default; {@code
     * storage.local.default} is platform legacy and not creatable via SPI.
     */
    static void assertLocalProviderIdAllowed(String providerId, String ownerAppCode) {
        if (!providerId.startsWith("storage.local.")) return;
        if (StorageCodes.DEFAULT_LOCAL_PROVIDER_ID.equals(providerId))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Legacy default local provider id is reserved");
        String expected = "storage.local." + ownerAppCode;
        if (!expected.equals(providerId))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Reserved local provider id must be storage.local.<ownerAppCode>");
    }

    Provider toProvider(Record row) {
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

    /** Overlay blank endpoint/region from bound Connection.configJson for S3 I/O (ADR-0160). */
    Provider effectiveForIo(Provider provider) {
        if (provider == null
                || !TYPE_S3.equals(provider.providerType())
                || provider.connectionId() == null
                || provider.connectionId().isBlank()) return provider;
        IntegrationConnectionLookup.ConnectionSnapshot bound =
                requireOwnedS3CompatibleConnection(
                        provider.connectionId(), provider.ownerAppCode());
        String endpoint =
                firstNonBlank(provider.endpoint(), configText(bound.configJson(), "endpoint"));
        String region = firstNonBlank(provider.region(), configText(bound.configJson(), "region"));
        if (endpoint == null)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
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
     * Missing / inactive / wrong-owner → identical NOT_FOUND; connector mismatch only after
     * ownership.
     */
    IntegrationConnectionLookup requireConnectionLookup() {
        IntegrationConnectionLookup lookup =
                connections
                        .resolve(
                                "framework.integration.connection-lookup",
                                "1.0.0",
                                IntegrationConnectionLookup.class)
                        .orElse(null);
        if (lookup == null)
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Integration connection lookup host is not deployed");
        return lookup;
    }

    IntegrationConnectionLookup.ConnectionSnapshot requireOwnedS3CompatibleConnection(
            String connectionId, String ownerAppCode) {
        if (ownerAppCode == null || ownerAppCode.isBlank())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "connectionId not found");
        IntegrationConnectionLookup.ConnectionSnapshot bound =
                requireConnectionLookup().findActive(connectionId, ownerAppCode).orElse(null);
        if (bound == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "connectionId not found");
        if (!CONNECTOR_S3_COMPATIBLE.equals(bound.connectorId()))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "connectionId must use connector " + CONNECTOR_S3_COMPATIBLE);
        return bound;
    }
}
