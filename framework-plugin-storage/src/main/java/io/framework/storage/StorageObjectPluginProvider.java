package io.framework.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.integration.IntegrationConnectionLookup;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.storage.StorageObjectAccess;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 存储插件：PROVIDER 配置 + OBJECT 目录（ADR-0039/0041/0161/0167）。
 *
 * <p>租户由 Core {@link AppScope} + Host 存强制；本插件不解析 CallerApp。
 */
public final class StorageObjectPluginProvider implements FrameworkPluginProvider {
    @Override
    public java.util.Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of(
                io.framework.storage.internal.StoragePluginRuntimeConfiguration.class);
    }

    public static final String PLUGIN_ID = "io.framework.storage";

    public static final String OBJECT_CONTRIBUTION_KEY = "object";
    public static final String PROVIDER_CONTRIBUTION_KEY = "provider";
    public static final String OBJECT_NODE_TYPE = "APP.io.framework.storage/OBJECT";
    public static final String PROVIDER_NODE_TYPE = "APP.io.framework.storage/PROVIDER";

    public static final String ACTION_PUT = "storage.object.put";
    public static final String ACTION_GET = "storage.object.get";
    public static final String ACTION_LIST = "storage.object.list";
    public static final String ACTION_DISABLE = "storage.object.disable";
    public static final String ACTION_PRESIGN_PUT = "storage.object.presign-put";
    public static final String ACTION_PRESIGN_GET = "storage.object.presign-get";
    public static final String ACTION_CONFIRM_PRESIGN = "storage.object.confirm-presign-put";

    public static final String ACTION_PROVIDER_CREATE = "storage.provider.create";
    public static final String ACTION_PROVIDER_UPDATE = "storage.provider.update";
    public static final String ACTION_PROVIDER_DISABLE = "storage.provider.disable";
    public static final String ACTION_PROVIDER_GET = "storage.provider.get";
    public static final String ACTION_PROVIDER_LIST = "storage.provider.list";
    public static final String ACTION_PROVIDER_SET_DEFAULT = "storage.provider.set-default";

    public static final String SERVICE_OBJECT = "framework.storage.object";
    public static final String SERVICE_SECRET = "framework.secret.material";
    public static final String SERVICE_CONNECTION_LOOKUP =
            "framework.integration.connection-lookup";

    /** S3 兼容后端（MinIO/RustFS/通用 S3）的 Integration Connector 类型；由 Host 在 ACTIVE 时登记（ADR-0160）。 */
    public static final String CONNECTOR_S3_COMPATIBLE = "s3.compatible";

    private final ObjectMapper mapper = new ObjectMapper();
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public void start(PluginContext context) {
        // s3.compatible is registered by Host FirstPartyConnectorContributionLifecycle on ACTIVE
        // (install-before-grant must not call shared SPI from start).
        this.pluginContext = Objects.requireNonNull(context, "context");
    }

    @Override
    public void stop() {
        this.pluginContext = null;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        return List.of(
                new NodeContribution(
                        OBJECT_CONTRIBUTION_KEY,
                        Map.of(
                                ACTION_PUT, this::put,
                                ACTION_GET, this::get,
                                ACTION_LIST, this::list,
                                ACTION_DISABLE, this::disable,
                                ACTION_PRESIGN_PUT, this::presignPut,
                                ACTION_PRESIGN_GET, this::presignGet,
                                ACTION_CONFIRM_PRESIGN, this::confirmPresign)),
                new NodeContribution(
                        PROVIDER_CONTRIBUTION_KEY,
                        Map.of(
                                ACTION_PROVIDER_CREATE, this::createProvider,
                                ACTION_PROVIDER_UPDATE, this::updateProvider,
                                ACTION_PROVIDER_DISABLE, this::disableProvider,
                                ACTION_PROVIDER_GET, this::getProvider,
                                ACTION_PROVIDER_LIST, this::listProviders,
                                ACTION_PROVIDER_SET_DEFAULT, this::setDefaultProvider)));
    }

    private JsonNode put(JsonNode input, AuthenticatedContext context) {
        PutRequest request = read(input, PutRequest.class);
        String owner = scopedOwner(request.ownerAppCode());
        if (request.contentBase64() == null || request.contentBase64().isBlank())
            throw new IllegalArgumentException("contentBase64 is required");
        byte[] content;
        try {
            content = Base64.getDecoder().decode(request.contentBase64().trim());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("contentBase64 is invalid", exception);
        }
        StorageObjectAccess.Provider provider =
                resolveProviderForCaller(request.providerId(), owner);
        StorageObjectAccess.S3Credentials credentials = resolveCredentials(provider);
        return mapper.valueToTree(
                ObjectView.from(
                        objects()
                                .put(
                                        request.objectId(),
                                        request.displayName(),
                                        request.contentType(),
                                        null,
                                        provider.providerId(),
                                        credentials,
                                        content)));
    }

    private JsonNode get(JsonNode input, AuthenticatedContext context) {
        GetRequest request = read(input, GetRequest.class);
        return objects()
                .findActive(request.objectId(), null)
                .<JsonNode>map(meta -> mapper.valueToTree(GetResponse.found(meta)))
                .orElseGet(() -> mapper.valueToTree(GetResponse.missing()));
    }

    private JsonNode list(JsonNode input, AuthenticatedContext context) {
        ListRequest request = read(input, ListRequest.class);
        scopedOwner(request.ownerAppCode());
        List<ObjectView> items = objects().listActive(null).stream().map(ObjectView::from).toList();
        return mapper.valueToTree(new ListResponse(items));
    }

    private JsonNode disable(JsonNode input, AuthenticatedContext context) {
        DisableRequest request = read(input, DisableRequest.class);
        scopedOwner();
        StorageObjectAccess.ObjectMeta active =
                objects()
                        .findActive(request.objectId(), null)
                        .orElseThrow(() -> new IllegalArgumentException("Object not found"));
        StorageObjectAccess.S3Credentials credentials = null;
        StorageObjectAccess.Provider provider =
                objects().findActiveProvider(active.providerId(), null).orElse(null);
        if (provider != null && StorageObjectAccess.TYPE_S3.equals(provider.providerType()))
            credentials = requireS3Credentials(provider);
        return mapper.valueToTree(
                ObjectView.from(
                        objects()
                                .disable(
                                        request.objectId(),
                                        request.expectedRevision(),
                                        null,
                                        credentials)));
    }

    private JsonNode presignPut(JsonNode input, AuthenticatedContext context) {
        PresignPutRequest request = read(input, PresignPutRequest.class);
        String owner = scopedOwner(request.ownerAppCode());
        StorageObjectAccess.Provider provider =
                resolveProviderForCaller(request.providerId(), owner);
        StorageObjectAccess.S3Credentials credentials = requireS3Credentials(provider);
        return mapper.valueToTree(
                PresignView.from(
                        objects()
                                .presignPut(
                                        request.objectId(),
                                        request.displayName(),
                                        request.contentType(),
                                        null,
                                        provider.providerId(),
                                        credentials,
                                        request.expireSeconds() == null
                                                ? 0
                                                : request.expireSeconds())));
    }

    private JsonNode presignGet(JsonNode input, AuthenticatedContext context) {
        PresignGetRequest request = read(input, PresignGetRequest.class);
        StorageObjectAccess.ObjectMeta meta =
                objects()
                        .findActive(request.objectId(), null)
                        .orElseThrow(() -> new IllegalArgumentException("Object not found"));
        StorageObjectAccess.Provider provider =
                objects()
                        .findActiveProvider(meta.providerId(), null)
                        .orElseThrow(() -> new IllegalArgumentException("Provider not found"));
        StorageObjectAccess.S3Credentials credentials = requireS3Credentials(provider);
        return mapper.valueToTree(
                PresignView.from(
                        objects()
                                .presignGet(
                                        request.objectId(),
                                        null,
                                        credentials,
                                        request.expireSeconds() == null
                                                ? 0
                                                : request.expireSeconds())));
    }

    private JsonNode confirmPresign(JsonNode input, AuthenticatedContext context) {
        ConfirmPresignRequest request = read(input, ConfirmPresignRequest.class);
        String owner = scopedOwner(request.ownerAppCode());
        assertProviderOwned(request.providerId(), owner);
        return mapper.valueToTree(
                ObjectView.from(
                        objects()
                                .confirmPresignedPut(
                                        request.objectId(),
                                        request.providerId(),
                                        request.displayName(),
                                        request.contentType(),
                                        null,
                                        request.storageKey(),
                                        request.sizeBytes(),
                                        request.contentSha256())));
    }

    private JsonNode createProvider(JsonNode input, AuthenticatedContext context) {
        ProviderCreateRequest request = read(input, ProviderCreateRequest.class);
        String owner = scopedOwner(request.ownerAppCode());
        String connectionId = blankToNull(request.connectionId());
        String secretRef = blankToNull(request.credentialSecretRef());
        if (connectionId != null) assertUsableS3Connection(connectionId, owner);
        if (secretRef != null) secrets().assertUsableByOwnerApp(secretRef, owner);
        return mapper.valueToTree(
                ProviderView.from(
                        objects()
                                .createProvider(
                                        request.providerId(),
                                        request.displayName(),
                                        request.providerType(),
                                        request.endpoint(),
                                        request.region(),
                                        request.bucketName(),
                                        request.prefix(),
                                        request.domain(),
                                        secretRef,
                                        connectionId,
                                        null,
                                        request.makeDefault() != null && request.makeDefault())));
    }

    private JsonNode updateProvider(JsonNode input, AuthenticatedContext context) {
        ProviderUpdateRequest request = read(input, ProviderUpdateRequest.class);
        String owner = scopedOwner(request.ownerAppCode());
        StorageObjectAccess.Provider current = assertProviderOwned(request.providerId(), owner);
        String connectionId =
                request.connectionId() == null
                        ? current.connectionId()
                        : blankToNull(request.connectionId());
        String secret =
                request.credentialSecretRef() == null
                        ? current.credentialSecretRef()
                        : blankToNull(request.credentialSecretRef());
        if (request.credentialSecretRef() != null && request.credentialSecretRef().isBlank())
            secret = null;
        if (request.connectionId() != null && request.connectionId().isBlank()) connectionId = null;
        if (connectionId != null) assertUsableS3Connection(connectionId, owner);
        if (secret != null) secrets().assertUsableByOwnerApp(secret, owner);
        return mapper.valueToTree(
                ProviderView.from(
                        objects()
                                .updateProvider(
                                        request.providerId(),
                                        request.displayName(),
                                        request.endpoint(),
                                        request.region(),
                                        request.bucketName(),
                                        request.prefix(),
                                        request.domain(),
                                        secret,
                                        connectionId,
                                        null,
                                        request.expectedRevision())));
    }

    private JsonNode disableProvider(JsonNode input, AuthenticatedContext context) {
        ProviderDisableRequest request = read(input, ProviderDisableRequest.class);
        return mapper.valueToTree(
                ProviderView.from(
                        objects()
                                .disableProvider(
                                        request.providerId(), request.expectedRevision(), null)));
    }

    private JsonNode getProvider(JsonNode input, AuthenticatedContext context) {
        ProviderGetRequest request = read(input, ProviderGetRequest.class);
        return objects()
                .findActiveProvider(request.providerId(), null)
                .<JsonNode>map(provider -> mapper.valueToTree(ProviderGetResponse.found(provider)))
                .orElseGet(() -> mapper.valueToTree(ProviderGetResponse.missing()));
    }

    private JsonNode listProviders(JsonNode input, AuthenticatedContext context) {
        List<ProviderView> items =
                objects().listActiveProviders(null).stream().map(ProviderView::from).toList();
        return mapper.valueToTree(new ProviderListResponse(items));
    }

    private JsonNode setDefaultProvider(JsonNode input, AuthenticatedContext context) {
        ProviderDisableRequest request = read(input, ProviderDisableRequest.class);
        return mapper.valueToTree(
                ProviderView.from(
                        objects()
                                .setDefaultProvider(
                                        request.providerId(), request.expectedRevision(), null)));
    }

    /** 平台 AppScope；可选校验请求体 owner 与 scope 一致（ADR-0167）。 */
    private static String scopedOwner() {
        return AppScope.requireOwnerAppCode();
    }

    private static String scopedOwner(String requestedOwnerAppCode) {
        return AppScope.resolveOwnerAppCode(requestedOwnerAppCode);
    }

    private StorageObjectAccess.S3Credentials resolveCredentials(
            StorageObjectAccess.Provider provider) {
        if (StorageObjectAccess.TYPE_LOCAL.equals(provider.providerType())) return null;
        return requireS3Credentials(provider);
    }

    private StorageObjectAccess.S3Credentials requireS3Credentials(
            StorageObjectAccess.Provider provider) {
        if (!StorageObjectAccess.TYPE_S3.equals(provider.providerType()))
            throw new IllegalArgumentException("Provider is not S3");
        String secretRef;
        if (provider.connectionId() != null && !provider.connectionId().isBlank()) {
            IntegrationConnectionLookup.ConnectionSnapshot connection =
                    requireOwnedS3Connection(provider.connectionId(), provider.ownerAppCode());
            secretRef = connection.secretRef();
        } else if (provider.credentialSecretRef() != null
                && !provider.credentialSecretRef().isBlank()) {
            secretRef = provider.credentialSecretRef();
        } else {
            throw new IllegalArgumentException(
                    "Provider connectionId or credentialSecretRef is required");
        }
        SecretMaterialAccess secrets = secrets();
        String owner = provider.ownerAppCode();
        if (owner == null || owner.isBlank())
            throw new IllegalArgumentException(
                    "Provider ownerAppCode is required for S3 credentials");
        return S3Credential.parse(secrets.resolvePlaintextForOwner(secretRef, owner));
    }

    private void assertUsableS3Connection(String connectionId, String ownerAppCode) {
        IntegrationConnectionLookup.ConnectionSnapshot connection =
                requireOwnedS3Connection(connectionId, ownerAppCode);
        secrets().assertUsableByOwnerApp(connection.secretRef(), ownerAppCode);
    }

    /**
     * Missing / inactive / wrong-owner / wrong-connector → identical not-found (no probe oracle).
     * Connector type is checked only after ownership matches.
     */
    private IntegrationConnectionLookup.ConnectionSnapshot requireOwnedS3Connection(
            String connectionId, String ownerAppCode) {
        if (ownerAppCode == null || ownerAppCode.isBlank())
            throw new IllegalArgumentException("connectionId not found");
        IntegrationConnectionLookup.ConnectionSnapshot connection =
                connections().findActive(connectionId, ownerAppCode).orElse(null);
        if (connection == null) throw new IllegalArgumentException("connectionId not found");
        if (!CONNECTOR_S3_COMPATIBLE.equals(connection.connectorId()))
            throw new IllegalArgumentException(
                    "connectionId must use connector " + CONNECTOR_S3_COMPATIBLE);
        return connection;
    }

    private StorageObjectAccess.Provider resolveProviderForCaller(
            String providerId, String ownerAppCode) {
        if (providerId == null || providerId.isBlank())
            return objects().ensureDefaultLocalProvider(ownerAppCode);
        return assertProviderOwned(providerId.trim(), ownerAppCode);
    }

    private StorageObjectAccess.Provider assertProviderOwned(
            String providerId, String ownerAppCode) {
        return objects()
                .findActiveProvider(providerId, ownerAppCode)
                .orElseThrow(() -> new IllegalArgumentException("Provider not found"));
    }

    private StorageObjectAccess objects() {
        return pluginContext.service(SERVICE_OBJECT, StorageObjectAccess.class);
    }

    private SecretMaterialAccess secrets() {
        return pluginContext.service(SERVICE_SECRET, SecretMaterialAccess.class);
    }

    private IntegrationConnectionLookup connections() {
        return pluginContext.service(SERVICE_CONNECTION_LOOKUP, IntegrationConnectionLookup.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private record ObjectView(
            String objectId,
            String providerId,
            String displayName,
            String contentType,
            long sizeBytes,
            String contentSha256,
            String ownerAppCode,
            String status,
            long revision) {
        static ObjectView from(StorageObjectAccess.ObjectMeta meta) {
            return new ObjectView(
                    meta.objectId(),
                    meta.providerId(),
                    meta.displayName(),
                    meta.contentType(),
                    meta.sizeBytes(),
                    meta.contentSha256(),
                    meta.ownerAppCode(),
                    meta.status(),
                    meta.revision());
        }
    }

    private record ProviderView(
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
            boolean isDefault,
            String status,
            long revision) {
        static ProviderView from(StorageObjectAccess.Provider provider) {
            return new ProviderView(
                    provider.providerId(),
                    provider.displayName(),
                    provider.providerType(),
                    provider.endpoint(),
                    provider.region(),
                    provider.bucketName(),
                    provider.prefix(),
                    provider.domain(),
                    provider.credentialSecretRef(),
                    provider.connectionId(),
                    provider.ownerAppCode(),
                    provider.isDefault(),
                    provider.status(),
                    provider.revision());
        }
    }

    private record PresignView(
            String url,
            String method,
            String objectId,
            String providerId,
            String storageKey,
            long expiresAtEpochSeconds) {
        static PresignView from(StorageObjectAccess.Presign presign) {
            return new PresignView(
                    presign.url(),
                    presign.method(),
                    presign.objectId(),
                    presign.providerId(),
                    presign.storageKey(),
                    presign.expiresAtEpochSeconds());
        }
    }

    private record PutRequest(
            String objectId,
            String displayName,
            String contentType,
            String ownerAppCode,
            String providerId,
            String contentBase64) {}

    private record GetRequest(String objectId) {}

    private record GetResponse(
            boolean found,
            String objectId,
            String providerId,
            String displayName,
            String contentType,
            Long sizeBytes,
            String contentSha256,
            String ownerAppCode,
            String status,
            Long revision) {
        static GetResponse found(StorageObjectAccess.ObjectMeta meta) {
            return new GetResponse(
                    true,
                    meta.objectId(),
                    meta.providerId(),
                    meta.displayName(),
                    meta.contentType(),
                    meta.sizeBytes(),
                    meta.contentSha256(),
                    meta.ownerAppCode(),
                    meta.status(),
                    meta.revision());
        }

        static GetResponse missing() {
            return new GetResponse(false, null, null, null, null, null, null, null, null, null);
        }
    }

    private record ListRequest(String ownerAppCode) {}

    private record ListResponse(List<ObjectView> items) {}

    private record DisableRequest(String objectId, long expectedRevision) {}

    private record PresignPutRequest(
            String objectId,
            String displayName,
            String contentType,
            String ownerAppCode,
            String providerId,
            Integer expireSeconds) {}

    private record PresignGetRequest(String objectId, Integer expireSeconds) {}

    private record ConfirmPresignRequest(
            String objectId,
            String providerId,
            String displayName,
            String contentType,
            String ownerAppCode,
            String storageKey,
            long sizeBytes,
            String contentSha256) {}

    private record ProviderCreateRequest(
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
            Boolean makeDefault) {}

    private record ProviderUpdateRequest(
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
            long expectedRevision) {}

    private record ProviderDisableRequest(String providerId, long expectedRevision) {}

    private record ProviderGetRequest(String providerId) {}

    private record ProviderGetResponse(
            boolean found,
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
            Boolean isDefault,
            String status,
            Long revision) {
        static ProviderGetResponse found(StorageObjectAccess.Provider provider) {
            return new ProviderGetResponse(
                    true,
                    provider.providerId(),
                    provider.displayName(),
                    provider.providerType(),
                    provider.endpoint(),
                    provider.region(),
                    provider.bucketName(),
                    provider.prefix(),
                    provider.domain(),
                    provider.credentialSecretRef(),
                    provider.connectionId(),
                    provider.ownerAppCode(),
                    provider.isDefault(),
                    provider.status(),
                    provider.revision());
        }

        static ProviderGetResponse missing() {
            return new ProviderGetResponse(
                    false, null, null, null, null, null, null, null, null, null, null, null, null,
                    null, null);
        }
    }

    private record ProviderListResponse(List<ProviderView> items) {}
}
