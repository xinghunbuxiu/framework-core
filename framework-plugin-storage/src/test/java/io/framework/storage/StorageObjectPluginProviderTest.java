package io.framework.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.app.AppScope;
import io.framework.api.app.CallerApps;
import io.framework.api.integration.IntegrationConnectionLookup;
import io.framework.api.node.NodeHandler;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.storage.StorageObjectAccess;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StorageObjectPluginProviderTest {
    private static final UUID APP_NODE = UUID.fromString("00000000-0000-4000-8000-000000000111");
    private static final String OWNER = "demo.app";

    private final StorageObjectPluginProvider provider = new StorageObjectPluginProvider();
    private final InMemoryStore store = new InMemoryStore();
    private final InMemoryConnections connections = new InMemoryConnections();
    private Map<String, NodeHandler> objectHandlers;
    private Map<String, NodeHandler> providerHandlers;

    @BeforeEach
    void setUp() {
        PluginContext context =
                new PluginContext() {
                    @Override
                    @SuppressWarnings("unchecked")
                    public <T> T service(String serviceId, Class<T> serviceContract) {
                        if (StorageObjectPluginProvider.SERVICE_OBJECT.equals(serviceId))
                            return (T) store;
                        if (StorageObjectPluginProvider.SERVICE_CONNECTION_LOOKUP.equals(serviceId))
                            return (T) connections;
                        if (StorageObjectPluginProvider.SERVICE_SECRET.equals(serviceId))
                            return (T)
                                    new SecretMaterialAccess() {
                                        @Override
                                        public void assertRegistered(String secretRef) {}

                                        @Override
                                        public void assertUsableByOwnerApp(
                                                String secretRef, String ownerAppCode) {
                                            if (!OWNER.equals(ownerAppCode))
                                                throw new IllegalArgumentException(
                                                        "secret owner mismatch");
                                        }

                                        @Override
                                        public boolean hasMaterial(String secretRef) {
                                            return true;
                                        }

                                        @Override
                                        public String resolvePlaintextForOwner(
                                                String secretRef, String ownerAppCode) {
                                            if (!OWNER.equals(ownerAppCode))
                                                throw new IllegalArgumentException(
                                                        "secret owner mismatch");
                                            return "{\"accessKey\":\"ak\",\"secretKey\":\"sk\"}";
                                        }
                                    };
                        throw new IllegalArgumentException(serviceId);
                    }

                    @Override
                    public Map<String, String> configuration() {
                        return Map.of();
                    }
                };
        Map<String, NodeContribution> byKey =
                provider.contribute(context).stream()
                        .collect(Collectors.toMap(NodeContribution::contributionKey, c -> c));
        objectHandlers = byKey.get(StorageObjectPluginProvider.OBJECT_CONTRIBUTION_KEY).handlers();
        providerHandlers =
                byKey.get(StorageObjectPluginProvider.PROVIDER_CONTRIBUTION_KEY).handlers();
        AppScope.enter(callerAuth());
    }

    @AfterEach
    void clearAppScope() {
        AppScope.clear();
    }

    @Test
    void putUsesPerAppDefaultLocalProvider() {
        AuthenticatedContext auth = callerAuth();
        var put =
                objectHandlers
                        .get(StorageObjectPluginProvider.ACTION_PUT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("objectId", "file.demo")
                                        .put("displayName", "demo.txt")
                                        .put("contentType", "text/plain")
                                        .put("ownerAppCode", OWNER)
                                        .put(
                                                "contentBase64",
                                                Base64.getEncoder()
                                                        .encodeToString("hello".getBytes())),
                                auth);
        assertEquals("file.demo", put.path("objectId").asText());
        assertEquals("storage.local.demo.app", put.path("providerId").asText());
        assertEquals(5, put.path("sizeBytes").asInt());
    }

    @Test
    void putRejectsMismatchedOwnerAppCode() {
        AuthenticatedContext auth = callerAuth();
        assertThrows(
                AppScope.AppScopeMismatchException.class,
                () ->
                        objectHandlers
                                .get(StorageObjectPluginProvider.ACTION_PUT)
                                .handle(
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("objectId", "file.demo")
                                                .put("displayName", "demo.txt")
                                                .put("contentType", "text/plain")
                                                .put("ownerAppCode", "other.app")
                                                .put(
                                                        "contentBase64",
                                                        Base64.getEncoder()
                                                                .encodeToString(
                                                                        "hello".getBytes())),
                                        auth));
    }

    @Test
    void createS3ProviderRequiresSecret() {
        AuthenticatedContext auth = callerAuth();
        var created =
                providerHandlers
                        .get(StorageObjectPluginProvider.ACTION_PROVIDER_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("providerId", "storage.rustfs.main")
                                        .put("displayName", "RustFS")
                                        .put("providerType", "S3")
                                        .put("endpoint", "http://127.0.0.1:9000")
                                        .put("bucketName", "ruoyi")
                                        .put("credentialSecretRef", "secret:rustfs")
                                        .put("ownerAppCode", OWNER)
                                        .put("makeDefault", false),
                                auth);
        assertEquals("storage.rustfs.main", created.path("providerId").asText());
        assertEquals("S3", created.path("providerType").asText());
        assertEquals(OWNER, created.path("ownerAppCode").asText());
        assertTrue(providerHandlers.containsKey(StorageObjectPluginProvider.ACTION_PROVIDER_LIST));
    }

    @Test
    void createS3ProviderAcceptsConnectionIdWithoutLegacySecret() {
        connections.put(
                new IntegrationConnectionLookup.ConnectionSnapshot(
                        "conn.minio.demo",
                        StorageObjectPluginProvider.CONNECTOR_S3_COMPATIBLE,
                        "MinIO",
                        "secret:minio-ak",
                        OWNER,
                        "{\"endpoint\":\"http://127.0.0.1:9000\",\"region\":\"us-east-1\"}",
                        "ACTIVE"));
        AuthenticatedContext auth = callerAuth();
        var created =
                providerHandlers
                        .get(StorageObjectPluginProvider.ACTION_PROVIDER_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("providerId", "storage.minio.via.connection")
                                        .put("displayName", "MinIO via Connection")
                                        .put("providerType", "S3")
                                        .put("bucketName", "uploads")
                                        .put("connectionId", "conn.minio.demo")
                                        .put("ownerAppCode", OWNER)
                                        .put("makeDefault", false),
                                auth);
        assertEquals("storage.minio.via.connection", created.path("providerId").asText());
        assertEquals("conn.minio.demo", created.path("connectionId").asText());
        assertTrue(
                created.path("credentialSecretRef").isNull()
                        || created.path("credentialSecretRef").asText().isBlank());
    }

    @Test
    void putRejectsForeignProvider() {
        seedWithoutAppScope(
                () ->
                        store.createProvider(
                                "storage.local.other.app",
                                "Other",
                                StorageObjectAccess.TYPE_LOCAL,
                                null,
                                null,
                                null,
                                "apps/other.app/",
                                null,
                                null,
                                null,
                                "other.app",
                                true));
        AuthenticatedContext auth = callerAuth();
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        objectHandlers
                                .get(StorageObjectPluginProvider.ACTION_PUT)
                                .handle(
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("objectId", "file.stolen")
                                                .put("displayName", "x")
                                                .put("contentType", "text/plain")
                                                .put("ownerAppCode", OWNER)
                                                .put("providerId", "storage.local.other.app")
                                                .put(
                                                        "contentBase64",
                                                        Base64.getEncoder()
                                                                .encodeToString("x".getBytes())),
                                        auth));
    }

    @Test
    void getHidesForeignObject() {
        store.put("file.a", "a", "text/plain", OWNER, null, null, "a".getBytes());
        seedWithoutAppScope(
                () ->
                        store.put(
                                "file.b",
                                "b",
                                "text/plain",
                                "other.app",
                                null,
                                null,
                                "b".getBytes()));
        AuthenticatedContext auth = callerAuth();
        var missing =
                objectHandlers
                        .get(StorageObjectPluginProvider.ACTION_GET)
                        .handle(
                                JsonNodeFactory.instance.objectNode().put("objectId", "file.b"),
                                auth);
        assertEquals(false, missing.path("found").asBoolean());
        var found =
                objectHandlers
                        .get(StorageObjectPluginProvider.ACTION_GET)
                        .handle(
                                JsonNodeFactory.instance.objectNode().put("objectId", "file.a"),
                                auth);
        assertEquals(true, found.path("found").asBoolean());
    }

    private void seedWithoutAppScope(Runnable seed) {
        AppScope.clear();
        try {
            seed.run();
        } finally {
            AppScope.enter(callerAuth());
        }
    }

    @Test
    void createS3ProviderRejectsForeignConnection() {
        connections.put(
                new IntegrationConnectionLookup.ConnectionSnapshot(
                        "conn.other",
                        StorageObjectPluginProvider.CONNECTOR_S3_COMPATIBLE,
                        "Other",
                        "secret:other",
                        "other.app",
                        "{\"endpoint\":\"http://127.0.0.1:9000\"}",
                        "ACTIVE"));
        AuthenticatedContext auth = callerAuth();
        IllegalArgumentException foreign =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                providerHandlers
                                        .get(StorageObjectPluginProvider.ACTION_PROVIDER_CREATE)
                                        .handle(
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("providerId", "storage.minio.foreign")
                                                        .put("displayName", "Foreign")
                                                        .put("providerType", "S3")
                                                        .put("bucketName", "uploads")
                                                        .put("connectionId", "conn.other")
                                                        .put("ownerAppCode", OWNER)
                                                        .put("makeDefault", false),
                                                auth));
        IllegalArgumentException missing =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                providerHandlers
                                        .get(StorageObjectPluginProvider.ACTION_PROVIDER_CREATE)
                                        .handle(
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("providerId", "storage.minio.missing")
                                                        .put("displayName", "Missing")
                                                        .put("providerType", "S3")
                                                        .put("bucketName", "uploads")
                                                        .put("connectionId", "conn.missing")
                                                        .put("ownerAppCode", OWNER)
                                                        .put("makeDefault", false),
                                                auth));
        assertEquals(missing.getMessage(), foreign.getMessage());
        assertEquals("connectionId not found", foreign.getMessage());
    }

    @Test
    void createS3ProviderHidesForeignWrongConnectorAsNotFound() {
        connections.put(
                new IntegrationConnectionLookup.ConnectionSnapshot(
                        "conn.http.other",
                        "http.rest",
                        "HTTP",
                        "secret:other",
                        "other.app",
                        "{}",
                        "ACTIVE"));
        AuthenticatedContext auth = callerAuth();
        IllegalArgumentException foreign =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                providerHandlers
                                        .get(StorageObjectPluginProvider.ACTION_PROVIDER_CREATE)
                                        .handle(
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put(
                                                                "providerId",
                                                                "storage.via.http.foreign")
                                                        .put("displayName", "Foreign HTTP")
                                                        .put("providerType", "S3")
                                                        .put("bucketName", "uploads")
                                                        .put("connectionId", "conn.http.other")
                                                        .put("ownerAppCode", OWNER)
                                                        .put("makeDefault", false),
                                                auth));
        assertEquals("connectionId not found", foreign.getMessage());
    }

    private static AuthenticatedContext callerAuth() {
        return new AuthenticatedContext(
                null,
                null,
                null,
                Map.of(
                        CallerApps.ATTR_APP_NODE_ID,
                        APP_NODE.toString(),
                        CallerApps.ATTR_APP_CODE,
                        OWNER));
    }

    private static final class InMemoryConnections implements IntegrationConnectionLookup {
        private final ConcurrentHashMap<String, ConnectionSnapshot> rows =
                new ConcurrentHashMap<>();

        void put(ConnectionSnapshot snapshot) {
            rows.put(snapshot.ownerAppCode() + "\0" + snapshot.connectionId(), snapshot);
        }

        @Override
        public Optional<ConnectionSnapshot> findActive(String connectionId) {
            var matches =
                    rows.values().stream()
                            .filter(snapshot -> connectionId.equals(snapshot.connectionId()))
                            .filter(snapshot -> "ACTIVE".equals(snapshot.status()))
                            .toList();
            if (matches.size() != 1) return Optional.empty();
            return Optional.of(matches.get(0));
        }

        @Override
        public Optional<ConnectionSnapshot> findActive(String connectionId, String ownerAppCode) {
            if (ownerAppCode == null || ownerAppCode.isBlank()) return Optional.empty();
            ConnectionSnapshot snapshot = rows.get(ownerAppCode + "\0" + connectionId);
            if (snapshot == null || !"ACTIVE".equals(snapshot.status())) return Optional.empty();
            return Optional.of(snapshot);
        }
    }

    private static final class InMemoryStore implements StorageObjectAccess {
        private final ConcurrentHashMap<String, Provider> providers = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, ObjectMeta> objects = new ConcurrentHashMap<>();

        private static String owner(String ownerAppCode) {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        }

        private static String ownerFilter(String ownerAppCode) {
            if (AppScope.isBound()) return AppScope.resolveOwnerAppCode(ownerAppCode);
            return ownerAppCode == null || ownerAppCode.isBlank() ? null : ownerAppCode.trim();
        }

        @Override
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
            String resolved = owner(ownerAppCode);
            OffsetDateTime now = OffsetDateTime.now();
            if (makeDefault)
                providers.replaceAll(
                        (id, provider) ->
                                resolved.equals(provider.ownerAppCode())
                                        ? copy(
                                                provider,
                                                false,
                                                provider.status(),
                                                provider.revision())
                                        : provider);
            Provider provider =
                    new Provider(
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
                            resolved,
                            makeDefault,
                            "ACTIVE",
                            1L,
                            now,
                            now);
            providers.put(providerId, provider);
            return provider;
        }

        @Override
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
            String resolved = owner(ownerAppCode);
            Provider current = findActiveProvider(providerId, resolved).orElseThrow();
            Provider next =
                    new Provider(
                            providerId,
                            displayName,
                            current.providerType(),
                            endpoint,
                            region,
                            bucketName,
                            prefix,
                            domain,
                            credentialSecretRef,
                            connectionId,
                            current.ownerAppCode(),
                            current.isDefault(),
                            "ACTIVE",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            providers.put(providerId, next);
            return next;
        }

        @Override
        public Provider disableProvider(
                String providerId, long expectedRevision, String ownerAppCode) {
            Provider current = findActiveProvider(providerId, owner(ownerAppCode)).orElseThrow();
            Provider next = copy(current, false, "DISABLED", expectedRevision + 1);
            providers.put(providerId, next);
            return next;
        }

        @Override
        public Provider setDefaultProvider(
                String providerId, long expectedRevision, String ownerAppCode) {
            Provider current = findActiveProvider(providerId, owner(ownerAppCode)).orElseThrow();
            providers.replaceAll(
                    (id, provider) ->
                            current.ownerAppCode().equals(provider.ownerAppCode())
                                    ? copy(provider, false, provider.status(), provider.revision())
                                    : provider);
            Provider next = copy(current, true, "ACTIVE", expectedRevision + 1);
            providers.put(providerId, next);
            return next;
        }

        @Override
        public Optional<Provider> findActiveProvider(String providerId) {
            Provider provider = providers.get(providerId);
            if (provider == null || !"ACTIVE".equals(provider.status())) return Optional.empty();
            return Optional.of(provider);
        }

        @Override
        public Optional<Provider> findActiveProvider(String providerId, String ownerAppCode) {
            String resolved = owner(ownerAppCode);
            return findActiveProvider(providerId)
                    .filter(provider -> resolved.equals(provider.ownerAppCode()));
        }

        @Override
        public Optional<Provider> findDefaultProvider() {
            return providers.values().stream()
                    .filter(Provider::isDefault)
                    .filter(provider -> "ACTIVE".equals(provider.status()))
                    .filter(provider -> provider.ownerAppCode() == null)
                    .findFirst();
        }

        @Override
        public Optional<Provider> findDefaultProvider(String ownerAppCode) {
            String resolved = owner(ownerAppCode);
            return providers.values().stream()
                    .filter(Provider::isDefault)
                    .filter(provider -> "ACTIVE".equals(provider.status()))
                    .filter(provider -> resolved.equals(provider.ownerAppCode()))
                    .findFirst();
        }

        @Override
        public Provider ensureDefaultLocalProvider(String ownerAppCode) {
            String resolved = owner(ownerAppCode);
            return findDefaultProvider(resolved)
                    .orElseGet(
                            () ->
                                    createProvider(
                                            "storage.local." + resolved,
                                            "Local",
                                            TYPE_LOCAL,
                                            null,
                                            null,
                                            null,
                                            "apps/" + resolved + "/",
                                            null,
                                            null,
                                            null,
                                            resolved,
                                            true));
        }

        @Override
        public List<Provider> listActiveProviders() {
            return listActiveProviders(null);
        }

        @Override
        public List<Provider> listActiveProviders(String ownerAppCode) {
            String filter = ownerFilter(ownerAppCode);
            return providers.values().stream()
                    .filter(provider -> "ACTIVE".equals(provider.status()))
                    .filter(provider -> filter == null || filter.equals(provider.ownerAppCode()))
                    .toList();
        }

        @Override
        public ObjectMeta put(
                String objectId,
                String displayName,
                String contentType,
                String ownerAppCode,
                String providerId,
                S3Credentials credentials,
                byte[] content) {
            String resolved = owner(ownerAppCode);
            Provider provider =
                    providerId == null || providerId.isBlank()
                            ? ensureDefaultLocalProvider(resolved)
                            : findActiveProvider(providerId).orElseThrow();
            if (provider.ownerAppCode() == null || !resolved.equals(provider.ownerAppCode()))
                throw new IllegalArgumentException("Provider does not belong to the requested App");
            OffsetDateTime now = OffsetDateTime.now();
            ObjectMeta meta =
                    new ObjectMeta(
                            objectId,
                            provider.providerId(),
                            displayName,
                            contentType,
                            content.length,
                            "sha",
                            resolved,
                            "ACTIVE",
                            1L,
                            now,
                            now);
            objects.put(objectKey(resolved, objectId), meta);
            return meta;
        }

        @Override
        public Presign presignPut(
                String objectId,
                String displayName,
                String contentType,
                String ownerAppCode,
                String providerId,
                S3Credentials credentials,
                int expireSeconds) {
            owner(ownerAppCode);
            return new Presign("http://example/put", "PUT", objectId, "p", "key", 1L);
        }

        @Override
        public Presign presignGet(
                String objectId,
                String ownerAppCode,
                S3Credentials credentials,
                int expireSeconds) {
            findActive(objectId, ownerAppCode).orElseThrow();
            return new Presign("http://example/get", "GET", objectId, "p", "key", 1L);
        }

        @Override
        public ObjectMeta confirmPresignedPut(
                String objectId,
                String providerId,
                String displayName,
                String contentType,
                String ownerAppCode,
                String storageKey,
                long sizeBytes,
                String contentSha256) {
            String resolved = owner(ownerAppCode);
            OffsetDateTime now = OffsetDateTime.now();
            return new ObjectMeta(
                    objectId,
                    providerId,
                    displayName,
                    contentType,
                    sizeBytes,
                    contentSha256,
                    resolved,
                    "ACTIVE",
                    1L,
                    now,
                    now);
        }

        @Override
        public Optional<ObjectMeta> findActive(String objectId, String ownerAppCode) {
            ObjectMeta meta = objects.get(objectKey(owner(ownerAppCode), objectId));
            if (meta == null || !"ACTIVE".equals(meta.status())) return Optional.empty();
            return Optional.of(meta);
        }

        @Override
        public List<ObjectMeta> listActive(String ownerAppCode) {
            String resolved = owner(ownerAppCode);
            return objects.values().stream()
                    .filter(meta -> resolved.equals(meta.ownerAppCode()))
                    .filter(meta -> "ACTIVE".equals(meta.status()))
                    .toList();
        }

        @Override
        public ObjectMeta disable(
                String objectId,
                long expectedRevision,
                String ownerAppCode,
                S3Credentials credentials) {
            String resolved = owner(ownerAppCode);
            ObjectMeta current = findActive(objectId, resolved).orElseThrow();
            ObjectMeta next =
                    new ObjectMeta(
                            current.objectId(),
                            current.providerId(),
                            current.displayName(),
                            current.contentType(),
                            current.sizeBytes(),
                            current.contentSha256(),
                            current.ownerAppCode(),
                            "DISABLED",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            objects.put(objectKey(resolved, objectId), next);
            return next;
        }

        private static String objectKey(String ownerAppCode, String objectId) {
            return ownerAppCode + "\0" + objectId;
        }

        @Override
        public int purgeExpiredPending(S3Credentials credentials) {
            return 0;
        }

        @Override
        public byte[] openMaterial(
                String objectId, String ownerAppCode, S3Credentials credentials) {
            findActive(objectId, ownerAppCode).orElseThrow();
            return new byte[0];
        }

        private static Provider copy(
                Provider provider, boolean isDefault, String status, long revision) {
            return new Provider(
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
                    isDefault,
                    status,
                    revision,
                    provider.createdAt(),
                    OffsetDateTime.now());
        }
    }
}
