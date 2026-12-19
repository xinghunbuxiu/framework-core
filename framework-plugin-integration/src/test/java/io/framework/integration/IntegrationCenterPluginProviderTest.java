package io.framework.integration;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.sun.net.httpserver.HttpServer;
import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntegrationCenterPluginProviderTest {
    private final IntegrationCenterPluginProvider provider = new IntegrationCenterPluginProvider();
    private final InMemoryConnections store = new InMemoryConnections();
    private String secretPlaintext = "unused";
    private final PluginContext context = new PluginContext() {
        @Override
        @SuppressWarnings("unchecked")
        public <T> T service(String serviceId, Class<T> serviceContract) {
            if (IntegrationCenterPluginProvider.SERVICE_CONNECTION_STORE.equals(serviceId))
                return (T) store;
            if (IntegrationCenterPluginProvider.SERVICE_SECRET_MATERIAL.equals(serviceId))
                return (T) new SecretMaterialAccess() {
                    @Override public void assertRegistered(String secretRef) {}
                    @Override public void assertUsableByOwnerApp(String secretRef, String ownerAppCode) {}
                    @Override public boolean hasMaterial(String secretRef) { return true; }
                    @Override public String resolvePlaintext(String secretRef) { return secretPlaintext; }
                };
            throw new IllegalStateException("unexpected service " + serviceId);
        }

        @Override public Map<String, String> configuration() { return Map.of(); }
    };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @BeforeEach
    void contribute() {
        provider.contribute(context);
    }

    @Test
    void contributesConnectorAndConnectionNodes() {
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, Function.identity()));
        assertEquals(2, byKey.size());
        assertTrue(byKey.get(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY).handlers()
            .containsKey(IntegrationCenterPluginProvider.ACTION_CONNECTION_CREATE));
    }

    @Test
    void listsProtocolConnectorCatalog() {
        var handlers = contribution(IntegrationCenterPluginProvider.CONNECTOR_CONTRIBUTION_KEY).handlers();
        var listed = handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTOR_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());
        assertEquals("http.rest", listed.path("items").get(0).path("connectorId").asText());
    }

    @Test
    void createsListsAndDeletesConnectionsWithOpaqueSecretRefOnly() {
        var handlers = contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY).handlers();
        var created = handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("connectionId", "demo.http.rest")
                .put("connectorId", "http.rest")
                .put("displayName", "Demo HTTP REST")
                .put("secretRef", "secret:demo-http-rest")
                .put("ownerAppCode", "demo.app"), auth);
        assertEquals("secret:demo-http-rest", created.path("secretRef").asText());
        assertEquals(1L, created.path("revision").asLong());

        var listed = handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var deleted = handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_DELETE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("connectionId", "demo.http.rest")
                .put("expectedRevision", 1), auth);
        assertEquals("DISABLED", deleted.path("status").asText());
        assertFalse(handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("connectionId", "demo.http.rest"), auth)
            .path("found").asBoolean());
    }

    @Test
    void invokesHttpRestConnectionWithoutEchoingSecretMaterial() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ping", exchange -> {
            byte[] response = "pong".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            secretPlaintext = "{\"baseUrl\":\"" + baseUrl + "\",\"authorizationHeader\":\"Bearer never-echo\"}";
            store.create("demo.http.rest", "http.rest", "Demo", "secret:demo-http-rest", "demo.app");

            var handlers = contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY).handlers();
            var invoked = handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_INVOKE)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("connectionId", "demo.http.rest")
                    .put("method", "GET")
                    .put("path", "/ping"), auth);

            assertEquals(200, invoked.path("statusCode").asInt());
            assertEquals("pong", invoked.path("body").asText());
            assertFalse(invoked.toString().contains("never-echo"));
            assertFalse(invoked.toString().contains(baseUrl));
        } finally {
            server.stop(0);
        }
    }

    private NodeContribution contribution(String key) {
        return provider.contribute(context).stream()
            .filter(contribution -> key.equals(contribution.contributionKey()))
            .findFirst()
            .orElseThrow();
    }

    private static final class InMemoryConnections implements IntegrationConnectionAccess {
        private final ConcurrentHashMap<String, Connection> rows = new ConcurrentHashMap<>();

        @Override
        public Connection create(String connectionId, String connectorId, String displayName,
                                 String secretRef, String ownerAppCode) {
            Connection connection = new Connection(connectionId, connectorId, displayName, secretRef,
                ownerAppCode, "ACTIVE", 1L, OffsetDateTime.now(), OffsetDateTime.now());
            rows.put(connectionId, connection);
            return connection;
        }

        @Override
        public Connection update(String connectionId, String displayName, String secretRef,
                                 long expectedRevision) {
            Connection current = rows.get(connectionId);
            Connection next = new Connection(connectionId, current.connectorId(),
                displayName, secretRef,
                current.ownerAppCode(), "ACTIVE", expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
            rows.put(connectionId, next);
            return next;
        }

        @Override
        public Connection delete(String connectionId, long expectedRevision) {
            Connection current = rows.remove(connectionId);
            return new Connection(current.connectionId(), current.connectorId(), current.displayName(),
                current.secretRef(), current.ownerAppCode(), "DISABLED", expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
        }

        @Override
        public List<Connection> listActive() {
            return new ArrayList<>(rows.values());
        }

        @Override
        public Optional<Connection> findActive(String connectionId) {
            return Optional.ofNullable(rows.get(connectionId));
        }
    }
}
