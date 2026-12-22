package io.framework.storage;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.node.NodeHandler;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.storage.StorageObjectAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageObjectPluginProviderTest {
    private final StorageObjectPluginProvider provider = new StorageObjectPluginProvider();
    private final InMemoryStore store = new InMemoryStore();
    private Map<String, NodeHandler> objectHandlers;
    private Map<String, NodeHandler> providerHandlers;

    @BeforeEach
    void setUp() {
        PluginContext context = new PluginContext() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> T service(String serviceId, Class<T> serviceContract) {
                if (StorageObjectPluginProvider.SERVICE_OBJECT.equals(serviceId))
                    return (T) store;
                if (StorageObjectPluginProvider.SERVICE_SECRET.equals(serviceId))
                    return (T) new SecretMaterialAccess() {
                        @Override public void assertRegistered(String secretRef) {}
                        @Override public void assertUsableByOwnerApp(String secretRef, String ownerAppCode) {}
                        @Override public boolean hasMaterial(String secretRef) { return true; }
                        @Override public String resolvePlaintext(String secretRef) {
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
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, c -> c));
        objectHandlers = byKey.get(StorageObjectPluginProvider.OBJECT_CONTRIBUTION_KEY).handlers();
        providerHandlers = byKey.get(StorageObjectPluginProvider.PROVIDER_CONTRIBUTION_KEY).handlers();
    }

    @Test
    void putUsesDefaultLocalProvider() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        var put = objectHandlers.get(StorageObjectPluginProvider.ACTION_PUT).handle(
            JsonNodeFactory.instance.objectNode()
                .put("objectId", "file.demo")
                .put("displayName", "demo.txt")
                .put("contentType", "text/plain")
                .put("ownerAppCode", "demo.app")
                .put("contentBase64", Base64.getEncoder().encodeToString("hello".getBytes())),
            auth);
        assertEquals("file.demo", put.path("objectId").asText());
        assertEquals("storage.local.default", put.path("providerId").asText());
        assertEquals(5, put.path("sizeBytes").asInt());
    }

    @Test
    void createS3ProviderRequiresSecret() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        var created = providerHandlers.get(StorageObjectPluginProvider.ACTION_PROVIDER_CREATE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("providerId", "storage.rustfs.main")
                .put("displayName", "RustFS")
                .put("providerType", "S3")
                .put("endpoint", "http://127.0.0.1:9000")
                .put("bucketName", "ruoyi")
                .put("credentialSecretRef", "secret:rustfs")
                .put("ownerAppCode", "demo.app")
                .put("makeDefault", false),
            auth);
        assertEquals("storage.rustfs.main", created.path("providerId").asText());
        assertEquals("S3", created.path("providerType").asText());
        assertTrue(providerHandlers.containsKey(StorageObjectPluginProvider.ACTION_PROVIDER_LIST));
    }

    private static final class InMemoryStore implements StorageObjectAccess {
        private final ConcurrentHashMap<String, Provider> providers = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, ObjectMeta> objects = new ConcurrentHashMap<>();

        InMemoryStore() {
            OffsetDateTime now = OffsetDateTime.now();
            providers.put("storage.local.default", new Provider(
                "storage.local.default", "Local", TYPE_LOCAL, null, null, null, null, null, null,
                true, "ACTIVE", 1L, now, now));
        }

        @Override
        public Provider createProvider(String providerId, String displayName, String providerType,
                                       String endpoint, String region, String bucketName, String prefix,
                                       String domain, String credentialSecretRef, boolean makeDefault) {
            OffsetDateTime now = OffsetDateTime.now();
            Provider provider = new Provider(providerId, displayName, providerType, endpoint, region,
                bucketName, prefix, domain, credentialSecretRef, makeDefault, "ACTIVE", 1L, now, now);
            providers.put(providerId, provider);
            return provider;
        }

        @Override
        public Provider updateProvider(String providerId, String displayName, String endpoint, String region,
                                       String bucketName, String prefix, String domain,
                                       String credentialSecretRef, long expectedRevision) {
            Provider current = providers.get(providerId);
            Provider next = new Provider(providerId, displayName, current.providerType(), endpoint, region,
                bucketName, prefix, domain, credentialSecretRef, current.isDefault(), "ACTIVE",
                expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            providers.put(providerId, next);
            return next;
        }

        @Override
        public Provider disableProvider(String providerId, long expectedRevision) {
            Provider current = providers.get(providerId);
            Provider next = new Provider(current.providerId(), current.displayName(), current.providerType(),
                current.endpoint(), current.region(), current.bucketName(), current.prefix(), current.domain(),
                current.credentialSecretRef(), false, "DISABLED", expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
            providers.put(providerId, next);
            return next;
        }

        @Override
        public Provider setDefaultProvider(String providerId, long expectedRevision) {
            providers.replaceAll((id, provider) -> new Provider(
                provider.providerId(), provider.displayName(), provider.providerType(), provider.endpoint(),
                provider.region(), provider.bucketName(), provider.prefix(), provider.domain(),
                provider.credentialSecretRef(), false, provider.status(), provider.revision(),
                provider.createdAt(), provider.updatedAt()));
            Provider current = providers.get(providerId);
            Provider next = new Provider(current.providerId(), current.displayName(), current.providerType(),
                current.endpoint(), current.region(), current.bucketName(), current.prefix(), current.domain(),
                current.credentialSecretRef(), true, "ACTIVE", expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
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
        public Optional<Provider> findDefaultProvider() {
            return providers.values().stream()
                .filter(Provider::isDefault)
                .filter(provider -> "ACTIVE".equals(provider.status()))
                .findFirst();
        }

        @Override
        public List<Provider> listActiveProviders() {
            return providers.values().stream()
                .filter(provider -> "ACTIVE".equals(provider.status()))
                .toList();
        }

        @Override
        public ObjectMeta put(String objectId, String displayName, String contentType, String ownerAppCode,
                            String providerId, S3Credentials credentials, byte[] content) {
            String resolved = providerId == null || providerId.isBlank()
                ? findDefaultProvider().orElseThrow().providerId()
                : providerId;
            OffsetDateTime now = OffsetDateTime.now();
            ObjectMeta meta = new ObjectMeta(objectId, resolved, displayName, contentType, content.length,
                "a".repeat(64), ownerAppCode, "ACTIVE", 1L, now, now);
            objects.put(objectId, meta);
            return meta;
        }

        @Override
        public Presign presignPut(String objectId, String displayName, String contentType, String ownerAppCode,
                                  String providerId, S3Credentials credentials, int expireSeconds) {
            return new Presign("http://example/presign", "PUT", objectId, providerId, "key", 1L);
        }

        @Override
        public Presign presignGet(String objectId, S3Credentials credentials, int expireSeconds) {
            return new Presign("http://example/get", "GET", objectId, "storage.rustfs.main", "key", 1L);
        }

        @Override
        public ObjectMeta confirmPresignedPut(String objectId, String providerId, String displayName,
                                              String contentType, String ownerAppCode, String storageKey,
                                              long sizeBytes, String contentSha256) {
            OffsetDateTime now = OffsetDateTime.now();
            ObjectMeta meta = new ObjectMeta(objectId, providerId, displayName, contentType, sizeBytes,
                contentSha256, ownerAppCode, "ACTIVE", 1L, now, now);
            objects.put(objectId, meta);
            return meta;
        }

        @Override
        public Optional<ObjectMeta> findActive(String objectId) {
            ObjectMeta meta = objects.get(objectId);
            if (meta == null || !"ACTIVE".equals(meta.status())) return Optional.empty();
            return Optional.of(meta);
        }

        @Override
        public List<ObjectMeta> listActive(String ownerAppCode) {
            return objects.values().stream()
                .filter(meta -> "ACTIVE".equals(meta.status()))
                .toList();
        }

        @Override
        public ObjectMeta disable(String objectId, long expectedRevision, S3Credentials credentials) {
            ObjectMeta current = objects.get(objectId);
            if (current != null && "DISABLED".equals(current.status()))
                return current;
            ObjectMeta next = new ObjectMeta(current.objectId(), current.providerId(), current.displayName(),
                current.contentType(), current.sizeBytes(), current.contentSha256(), current.ownerAppCode(),
                "DISABLED", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            objects.put(objectId, next);
            return next;
        }

        @Override
        public int purgeExpiredPending(S3Credentials credentials) {
            return 0;
        }

        @Override
        public byte[] openMaterial(String objectId, S3Credentials credentials) {
            return new byte[0];
        }
    }
}
