package io.framework.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.sun.net.httpserver.HttpServer;
import io.framework.api.app.AppScope;
import io.framework.api.app.CallerApps;
import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.integration.IntegrationConnectorCatalogAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IntegrationCenterPluginProviderTest {
    private static final UUID APP_NODE = UUID.fromString("00000000-0000-4000-8000-000000000222");
    private static final String OWNER = "demo.app";

    private final IntegrationCenterPluginProvider provider =
            new IntegrationCenterPluginProvider(HttpRestInvoker.forLocalLoopbackTests());
    private final InMemoryConnections store = new InMemoryConnections();
    private final InMemoryConnectorCatalog catalog = new InMemoryConnectorCatalog();
    private String secretPlaintext = "unused";
    private final PluginContext context =
            new PluginContext() {
                @Override
                @SuppressWarnings("unchecked")
                public <T> T service(String serviceId, Class<T> serviceContract) {
                    if (IntegrationCenterPluginProvider.SERVICE_CONNECTION_STORE.equals(serviceId))
                        return (T) store;
                    if (IntegrationCenterPluginProvider.SERVICE_CONNECTOR_CATALOG.equals(serviceId))
                        return (T) catalog;
                    if (IntegrationCenterPluginProvider.SERVICE_SECRET_MATERIAL.equals(serviceId))
                        return (T)
                                new SecretMaterialAccess() {
                                    @Override
                                    public void assertRegistered(String secretRef) {}

                                    @Override
                                    public void assertUsableByOwnerApp(
                                            String secretRef, String ownerAppCode) {}

                                    @Override
                                    public boolean hasMaterial(String secretRef) {
                                        return true;
                                    }

                                    @Override
                                    public String resolvePlaintextForOwner(
                                            String secretRef, String ownerAppCode) {
                                        return secretPlaintext;
                                    }
                                };
                    throw new IllegalStateException("unexpected service " + serviceId);
                }

                @Override
                public Map<String, String> configuration() {
                    return Map.of();
                }
            };
    private final AuthenticatedContext auth = callerAuth(OWNER);

    @BeforeEach
    void contribute() {
        AppScope.enter(auth);
        provider.contribute(context);
        provider.start(context);
        // Host registers http.rest on ACTIVE; unit fixture seeds the same contribution.
        catalog.register(
                IntegrationCenterPluginProvider.PLUGIN_ID,
                IntegrationCenterPluginProvider.CONNECTOR_HTTP_REST,
                "HTTP REST");
    }

    @AfterEach
    void clearAppScope() {
        AppScope.clear();
    }

    @Test
    void contributesConnectorAndConnectionNodes() {
        Map<String, NodeContribution> byKey =
                provider.contribute(context).stream()
                        .collect(
                                Collectors.toMap(
                                        NodeContribution::contributionKey, Function.identity()));
        assertEquals(2, byKey.size());
        assertTrue(
                byKey.get(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(IntegrationCenterPluginProvider.ACTION_CONNECTION_CREATE));
        assertTrue(
                byKey.get(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(IntegrationCenterPluginProvider.ACTION_WEBHOOK_ACCEPT));
    }

    @Test
    void acceptsWebhookEventsAgainstActiveConnection() {
        secretPlaintext = "{\"baseUrl\":\"https://api.example.test\"}";
        store.create(
                "demo.http.rest", "http.rest", "Demo", "secret:demo-http-rest", "demo.app", "{}");
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers();
        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_ACCEPT)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("eventId", "wh_1")
                                    .put("connectionId", "demo.http.rest")
                                    .set(
                                            "payload",
                                            JsonNodeFactory.instance.objectNode().put("ok", true)),
                            auth);
            throw new AssertionError("expected missing enqueueSync");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("enqueueSync"));
        }

        var accepted =
                handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_ACCEPT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("eventId", "wh_1")
                                        .put("connectionId", "demo.http.rest")
                                        .put("enqueueSync", false)
                                        .set(
                                                "payload",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("ok", true)),
                                auth);
        assertTrue(accepted.path("accepted").asBoolean());
        assertEquals("ACCEPTED", accepted.path("status").asText());
        assertFalse(accepted.path("enqueueSync").asBoolean());
        assertTrue(accepted.path("syncJobId").isNull());
        assertFalse(accepted.path("duplicate").asBoolean());

        var replay =
                handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_ACCEPT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("eventId", "wh_1")
                                        .put("connectionId", "demo.http.rest")
                                        .put("enqueueSync", false)
                                        .set(
                                                "payload",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("ok", true)),
                                auth);
        assertTrue(replay.path("accepted").asBoolean());
        assertTrue(replay.path("duplicate").asBoolean());
        assertEquals("ACCEPTED", replay.path("status").asText());
        assertFalse(replay.path("enqueueSync").asBoolean());

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_LIST_ACCEPTED)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("connectionId", "demo.http.rest"),
                            auth);
            throw new AssertionError("expected missing limit");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("limit"));
        }

        var listed =
                handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_LIST_ACCEPTED)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest")
                                        .put("limit", 20),
                                auth);
        assertEquals(1, listed.path("items").size());
        assertEquals("wh_1", listed.path("items").get(0).path("eventId").asText());

        var got =
                handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_GET)
                        .handle(JsonNodeFactory.instance.objectNode().put("eventId", "wh_1"), auth);
        assertTrue(got.path("found").asBoolean());
        assertEquals("ACCEPTED", got.path("status").asText());
    }

    @Test
    void webhookAcceptFanOutEnqueuesInboundSyncWithSameId() {
        secretPlaintext = "{\"baseUrl\":\"https://api.example.test\"}";
        store.create(
                "demo.http.rest", "http.rest", "Demo", "secret:demo-http-rest", "demo.app", "{}");
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers();

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_ACCEPT)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("eventId", "wh_fan")
                                    .put("connectionId", "demo.http.rest")
                                    .put("enqueueSync", true)
                                    .set(
                                            "payload",
                                            JsonNodeFactory.instance.objectNode().put("sku", "A")),
                            auth);
            throw new AssertionError("expected missing resourceType");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("resourceType"));
        }

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_ACCEPT)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("eventId", "wh_fan_nomap")
                                    .put("connectionId", "demo.http.rest")
                                    .put("enqueueSync", true)
                                    .put("resourceType", "sku")
                                    .set(
                                            "payload",
                                            JsonNodeFactory.instance.objectNode().put("sku", "A")),
                            auth);
            throw new AssertionError("expected missing Sync mapping");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("mapping"));
        }

        createEmptyMapping(handlers, "demo.http.rest", "sku");
        var accepted =
                handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_ACCEPT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("eventId", "wh_fan")
                                        .put("connectionId", "demo.http.rest")
                                        .put("enqueueSync", true)
                                        .put("resourceType", "sku")
                                        .set(
                                                "payload",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("sku", "A")),
                                auth);
        assertTrue(accepted.path("accepted").asBoolean());
        assertTrue(accepted.path("enqueueSync").asBoolean());
        assertEquals("wh_fan", accepted.path("syncJobId").asText());

        var sync =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_GET)
                        .handle(JsonNodeFactory.instance.objectNode().put("jobId", "wh_fan"), auth);
        assertTrue(sync.path("found").asBoolean());
        assertEquals("INBOUND", sync.path("direction").asText());
        assertEquals("sku", sync.path("resourceType").asText());
        assertEquals("ACCEPTED", sync.path("status").asText());
    }

    @Test
    void webhookAcceptVerifiesHmacWhenSecretConfigured() {
        secretPlaintext =
                "{\"baseUrl\":\"https://api.example.test\",\"webhookHmacSecret\":\"whsec_test\"}";
        store.create(
                "demo.http.rest", "http.rest", "Demo", "secret:demo-http-rest", "demo.app", "{}");
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers();
        var payload = JsonNodeFactory.instance.objectNode().put("ok", true);
        String signature = WebhookHmac.hexOf("whsec_test", payload.toString());
        long now = java.time.Instant.now().getEpochSecond();

        var accepted =
                handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_ACCEPT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("eventId", "wh_signed")
                                        .put("connectionId", "demo.http.rest")
                                        .put("enqueueSync", false)
                                        .put("signature", signature)
                                        .put("timestampEpochSeconds", now)
                                        .set("payload", payload),
                                auth);
        assertTrue(accepted.path("accepted").asBoolean());
        assertFalse(accepted.path("duplicate").asBoolean());

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_ACCEPT)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("eventId", "wh_stale")
                                    .put("connectionId", "demo.http.rest")
                                    .put("enqueueSync", false)
                                    .put("signature", signature)
                                    .put("timestampEpochSeconds", now - 301)
                                    .set("payload", payload),
                            auth);
            throw new AssertionError("expected timestamp skew");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("timestamp"));
        }

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_ACCEPT)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("eventId", "wh_bad")
                                    .put("connectionId", "demo.http.rest")
                                    .put("enqueueSync", false)
                                    .put("signature", "00")
                                    .set("payload", payload),
                            auth);
            throw new AssertionError("expected signature mismatch");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("signature"));
        }
        assertFalse(
                handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_GET)
                        .handle(
                                JsonNodeFactory.instance.objectNode().put("eventId", "wh_bad"),
                                auth)
                        .path("found")
                        .asBoolean());
        assertFalse(
                handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_GET)
                        .handle(
                                JsonNodeFactory.instance.objectNode().put("eventId", "wh_stale"),
                                auth)
                        .path("found")
                        .asBoolean());
    }

    @Test
    void listsProtocolConnectorCatalog() {
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTOR_CONTRIBUTION_KEY).handlers();
        var listed =
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTOR_LIST)
                        .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());
        assertEquals("http.rest", listed.path("items").get(0).path("connectorId").asText());
        assertEquals(
                IntegrationCenterPluginProvider.PLUGIN_ID,
                listed.path("items").get(0).path("contributingPluginId").asText());
    }

    @Test
    void acceptsThirdPartyConnectorRegistrationWithoutRestart() {
        catalog.register("io.third.party.feie", "printer.feie.cloud", "Feie Cloud Printer");
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTOR_CONTRIBUTION_KEY).handlers();
        var listed =
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTOR_LIST)
                        .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(2, listed.path("items").size());
        var created =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers()
                        .get(IntegrationCenterPluginProvider.ACTION_CONNECTION_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.feie.cloud")
                                        .put("connectorId", "printer.feie.cloud")
                                        .put("displayName", "Store Feie")
                                        .put("secretRef", "secret:feie-ak")
                                        .put("ownerAppCode", "demo.app")
                                        .put("configJson", "{\"memberCode\":\"x\"}"),
                                auth);
        assertEquals("printer.feie.cloud", created.path("connectorId").asText());
        assertEquals("{\"memberCode\":\"x\"}", created.path("configJson").asText());
    }

    @Test
    void createsListsAndDeletesConnectionsWithOpaqueSecretRefOnly() {
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers();
        var created =
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest")
                                        .put("connectorId", "http.rest")
                                        .put("displayName", "Demo HTTP REST")
                                        .put("secretRef", "secret:demo-http-rest")
                                        .put("ownerAppCode", OWNER),
                                auth);
        assertEquals("secret:demo-http-rest", created.path("secretRef").asText());
        assertEquals(OWNER, created.path("ownerAppCode").asText());
        assertEquals(1L, created.path("revision").asLong());

        var listed =
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_LIST)
                        .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var deleted =
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_DELETE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals("DISABLED", deleted.path("status").asText());
        assertFalse(
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_GET)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest"),
                                auth)
                        .path("found")
                        .asBoolean());
    }

    @Test
    void connectionListGetAndMutateHideForeignOwner() {
        store.create("foreign.http", "http.rest", "Foreign", "secret:foreign", "other.app", "{}");
        store.create("demo.http.rest", "http.rest", "Demo", "secret:demo", OWNER, "{}");
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers();

        var listed =
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_LIST)
                        .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());
        assertEquals("demo.http.rest", listed.path("items").get(0).path("connectionId").asText());

        assertFalse(
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_GET)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "foreign.http"),
                                auth)
                        .path("found")
                        .asBoolean());

        IllegalArgumentException missing =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                handlers.get(
                                                IntegrationCenterPluginProvider
                                                        .ACTION_CONNECTION_DELETE)
                                        .handle(
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("connectionId", "missing.http")
                                                        .put("expectedRevision", 1),
                                                auth));
        IllegalArgumentException foreign =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                handlers.get(
                                                IntegrationCenterPluginProvider
                                                        .ACTION_CONNECTION_DELETE)
                                        .handle(
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("connectionId", "foreign.http")
                                                        .put("expectedRevision", 1),
                                                auth));
        assertEquals(missing.getMessage(), foreign.getMessage());
        assertEquals("Connection not found", foreign.getMessage());
    }

    @Test
    void createAllowsSameConnectionIdAcrossApps() {
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers();
        handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("connectionId", "shared.http")
                                .put("connectorId", "http.rest")
                                .put("displayName", "Mine")
                                .put("secretRef", "secret:mine")
                                .put("ownerAppCode", OWNER),
                        auth);
        var otherAuth = callerAuth("other.app");
        AppScope.enter(otherAuth);
        var other =
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "shared.http")
                                        .put("connectorId", "http.rest")
                                        .put("displayName", "Theirs")
                                        .put("secretRef", "secret:theirs")
                                        .put("ownerAppCode", "other.app"),
                                otherAuth);
        assertEquals("other.app", other.path("ownerAppCode").asText());
        assertEquals(2, store.listActive(null).size());
        assertTrue(
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_GET)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "shared.http"),
                                otherAuth)
                        .path("found")
                        .asBoolean());
        AppScope.enter(auth);
        assertTrue(
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_GET)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "shared.http"),
                                auth)
                        .path("found")
                        .asBoolean());
    }

    @Test
    void rejectsConnectionDeleteWhileAcceptedSyncExists() {
        store.create(
                "demo.http.rest", "http.rest", "Demo", "secret:demo-http-rest", "demo.app", "{}");
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers();
        createEmptyMapping(handlers, "demo.http.rest", "order");
        createOutboundTemplate(handlers, "demo.http.rest", "order");
        handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_ACCEPT)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("jobId", "sync_block_delete")
                                .put("connectionId", "demo.http.rest")
                                .put("direction", "OUTBOUND")
                                .put("resourceType", "order")
                                .set(
                                        "request",
                                        JsonNodeFactory.instance.objectNode().put("cursor", "0")),
                        auth);

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_DELETE)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("connectionId", "demo.http.rest")
                                    .put("expectedRevision", 1),
                            auth);
            throw new AssertionError("expected ACCEPTED Sync to block delete");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("ACCEPTED"));
        }

        store.markSyncFailed("sync_block_delete", OWNER, 1L);
        var deleted =
                handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_DELETE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals("DISABLED", deleted.path("status").asText());
    }

    @Test
    void failsAcceptedWebhookAndSyncViaGate() {
        secretPlaintext = "{\"baseUrl\":\"https://api.example.test\"}";
        store.create(
                "demo.http.rest", "http.rest", "Demo", "secret:demo-http-rest", "demo.app", "{}");
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers();
        createEmptyMapping(handlers, "demo.http.rest", "order");
        createOutboundTemplate(handlers, "demo.http.rest", "order");

        handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_ACCEPT)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("eventId", "wh_fail_1")
                                .put("connectionId", "demo.http.rest")
                                .put("enqueueSync", false)
                                .set(
                                        "payload",
                                        JsonNodeFactory.instance.objectNode().put("ok", true)),
                        auth);
        var webhookFailed =
                handlers.get(IntegrationCenterPluginProvider.ACTION_WEBHOOK_FAIL)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("eventId", "wh_fail_1")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals("FAILED", webhookFailed.path("status").asText());

        handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_ACCEPT)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("jobId", "sync_fail_1")
                                .put("connectionId", "demo.http.rest")
                                .put("direction", "OUTBOUND")
                                .put("resourceType", "order")
                                .set(
                                        "request",
                                        JsonNodeFactory.instance.objectNode().put("cursor", "0")),
                        auth);
        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_MAPPING_DELETE)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("connectionId", "demo.http.rest")
                                    .put("resourceType", "order")
                                    .put("expectedRevision", 1),
                            auth);
            throw new AssertionError("expected ACCEPTED Sync to block mapping delete");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("ACCEPTED"));
        }
        var syncFailed =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_FAIL)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("jobId", "sync_fail_1")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals("FAILED", syncFailed.path("status").asText());
        var mappingDeleted =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_MAPPING_DELETE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest")
                                        .put("resourceType", "order")
                                        .put("expectedRevision", 1),
                                auth);
        assertTrue(mappingDeleted.path("deleted").asBoolean());
    }

    @Test
    void executesOutboundSyncWithMappedHttpEvidence() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/ping",
                exchange -> {
                    // Drain request body so HttpClient POST completes cleanly.
                    exchange.getRequestBody().readAllBytes();
                    byte[] response =
                            "{\"data\":{\"tradeNo\":\"T9\"}}".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, response.length);
                    try (OutputStream output = exchange.getResponseBody()) {
                        output.write(response);
                    }
                });
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            secretPlaintext =
                    "{\"baseUrl\":\"" + baseUrl + "\",\"authorizationHeader\":\"Bearer tok\"}";
            store.create(
                    "demo.http.rest",
                    "http.rest",
                    "Demo",
                    "secret:demo-http-rest",
                    "demo.app",
                    "{}");
            var handlers =
                    contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                            .handlers();

            com.fasterxml.jackson.databind.node.ObjectNode mappingSpec =
                    JsonNodeFactory.instance.objectNode();
            mappingSpec.putArray("request");
            mappingSpec
                    .putArray("response")
                    .addObject()
                    .put("op", "copy")
                    .put("from", "data.tradeNo")
                    .put("to", "channelTradeId");
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_MAPPING_CREATE)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("connectionId", "demo.http.rest")
                                    .put("resourceType", "order")
                                    .set("spec", mappingSpec),
                            auth);
            com.fasterxml.jackson.databind.node.ObjectNode resource =
                    JsonNodeFactory.instance.objectNode();
            resource.put("connectionId", "demo.http.rest");
            resource.put("resourceType", "order");
            resource.put("method", "POST");
            resource.put("path", "/ping");
            resource.set("headers", JsonNodeFactory.instance.objectNode());
            resource.set("query", JsonNodeFactory.instance.objectNode());
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_CREATE)
                    .handle(resource, auth);
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_ACCEPT)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("jobId", "sync_exec_1")
                                    .put("connectionId", "demo.http.rest")
                                    .put("direction", "OUTBOUND")
                                    .put("resourceType", "order")
                                    .set(
                                            "request",
                                            JsonNodeFactory.instance
                                                    .objectNode()
                                                    .put("cursor", "0")),
                            auth);

            var executed =
                    handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_EXECUTE)
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("jobId", "sync_exec_1"),
                                    auth);
            assertEquals("COMPLETED", executed.path("status").asText());
            assertEquals(200, executed.path("httpStatus").asInt());
            assertTrue(executed.path("responseJson").asText().contains("channelTradeId"));
            assertTrue(executed.path("responseJson").asText().contains("T9"));
            assertFalse(executed.toString().contains("Bearer tok"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void executeSyncRecordsFailureKindOnUpstream5xx() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/down",
                exchange -> {
                    exchange.getRequestBody().readAllBytes();
                    byte[] response = "unavailable".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(503, response.length);
                    try (OutputStream output = exchange.getResponseBody()) {
                        output.write(response);
                    }
                });
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            secretPlaintext = "{\"baseUrl\":\"" + baseUrl + "\"}";
            store.create(
                    "demo.http.rest",
                    "http.rest",
                    "Demo",
                    "secret:demo-http-rest",
                    "demo.app",
                    "{}");
            var handlers =
                    contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                            .handlers();
            com.fasterxml.jackson.databind.node.ObjectNode mappingSpec =
                    JsonNodeFactory.instance.objectNode();
            mappingSpec.putArray("request");
            mappingSpec.putArray("response");
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_MAPPING_CREATE)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("connectionId", "demo.http.rest")
                                    .put("resourceType", "order")
                                    .set("spec", mappingSpec),
                            auth);
            com.fasterxml.jackson.databind.node.ObjectNode resource =
                    JsonNodeFactory.instance.objectNode();
            resource.put("connectionId", "demo.http.rest");
            resource.put("resourceType", "order");
            resource.put("method", "GET");
            resource.put("path", "/down");
            resource.set("headers", JsonNodeFactory.instance.objectNode());
            resource.set("query", JsonNodeFactory.instance.objectNode());
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_CREATE)
                    .handle(resource, auth);
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_ACCEPT)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("jobId", "sync_fail_5xx")
                                    .put("connectionId", "demo.http.rest")
                                    .put("direction", "OUTBOUND")
                                    .put("resourceType", "order")
                                    .set("request", JsonNodeFactory.instance.objectNode()),
                            auth);
            var executed =
                    handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_EXECUTE)
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("jobId", "sync_fail_5xx"),
                                    auth);
            assertEquals("FAILED", executed.path("status").asText());
            assertEquals(503, executed.path("httpStatus").asInt());
            assertTrue(executed.path("responseJson").asText().contains("UPSTREAM_5XX"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void invokesHttpRestConnectionWithoutEchoingSecretMaterial() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/ping",
                exchange -> {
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
            secretPlaintext =
                    "{\"baseUrl\":\""
                            + baseUrl
                            + "\",\"authorizationHeader\":\"Bearer never-echo\"}";
            store.create(
                    "demo.http.rest",
                    "http.rest",
                    "Demo",
                    "secret:demo-http-rest",
                    "demo.app",
                    "{}");

            var handlers =
                    contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                            .handlers();
            var invoked =
                    handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_INVOKE)
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("connectionId", "demo.http.rest")
                                            .put("method", "GET")
                                            .put("path", "/ping"),
                                    auth);

            assertEquals(200, invoked.path("statusCode").asInt());
            assertEquals("pong", invoked.path("body").asText());
            assertFalse(invoked.toString().contains("never-echo"));
            assertFalse(invoked.toString().contains(baseUrl));
        } finally {
            server.stop(0);
        }
    }

    private static AuthenticatedContext callerAuth(String ownerAppCode) {
        return new AuthenticatedContext(
                null,
                null,
                null,
                Map.of(
                        CallerApps.ATTR_APP_NODE_ID,
                        APP_NODE.toString(),
                        CallerApps.ATTR_APP_CODE,
                        ownerAppCode));
    }

    private NodeContribution contribution(String key) {
        return provider.contribute(context).stream()
                .filter(contribution -> key.equals(contribution.contributionKey()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void acceptsSyncJobsAgainstActiveConnectionWithoutSoftDefaults() {
        store.create(
                "demo.http.rest", "http.rest", "Demo", "secret:demo-http-rest", "demo.app", "{}");
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers();

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_ACCEPT)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("connectionId", "demo.http.rest")
                                    .put("direction", "OUTBOUND")
                                    .put("resourceType", "order")
                                    .set("request", JsonNodeFactory.instance.objectNode()),
                            auth);
            throw new AssertionError("expected missing jobId");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("jobId"));
        }

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_LIST_ACCEPTED)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("connectionId", "demo.http.rest"),
                            auth);
            throw new AssertionError("expected missing limit");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("limit"));
        }

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_ACCEPT)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("jobId", "sync_missing_catalog")
                                    .put("connectionId", "demo.http.rest")
                                    .put("direction", "OUTBOUND")
                                    .put("resourceType", "order")
                                    .set(
                                            "request",
                                            JsonNodeFactory.instance
                                                    .objectNode()
                                                    .put("cursor", "0")),
                            auth);
            throw new AssertionError("expected missing Sync mapping");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("mapping"));
        }

        createEmptyMapping(handlers, "demo.http.rest", "order");
        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_ACCEPT)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("jobId", "sync_missing_template")
                                    .put("connectionId", "demo.http.rest")
                                    .put("direction", "OUTBOUND")
                                    .put("resourceType", "order")
                                    .set(
                                            "request",
                                            JsonNodeFactory.instance
                                                    .objectNode()
                                                    .put("cursor", "0")),
                            auth);
            throw new AssertionError("expected missing Sync resource template");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("template"));
        }

        createOutboundTemplate(handlers, "demo.http.rest", "order");
        var accepted =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_ACCEPT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("jobId", "sync_1")
                                        .put("connectionId", "demo.http.rest")
                                        .put("direction", "OUTBOUND")
                                        .put("resourceType", "order")
                                        .set(
                                                "request",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("cursor", "0")),
                                auth);
        assertTrue(accepted.path("accepted").asBoolean());
        assertEquals("ACCEPTED", accepted.path("status").asText());
        assertEquals("OUTBOUND", accepted.path("direction").asText());

        var listed =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_LIST_ACCEPTED)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest")
                                        .put("limit", 20),
                                auth);
        assertEquals(1, listed.path("items").size());
        assertEquals("sync_1", listed.path("items").get(0).path("jobId").asText());

        var got =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_GET)
                        .handle(JsonNodeFactory.instance.objectNode().put("jobId", "sync_1"), auth);
        assertTrue(got.path("found").asBoolean());
        assertEquals("order", got.path("resourceType").asText());
    }

    private void createEmptyMapping(
            Map<String, io.framework.api.node.NodeHandler> handlers,
            String connectionId,
            String resourceType) {
        com.fasterxml.jackson.databind.node.ObjectNode spec = JsonNodeFactory.instance.objectNode();
        spec.putArray("request");
        spec.putArray("response");
        com.fasterxml.jackson.databind.node.ObjectNode create =
                JsonNodeFactory.instance.objectNode();
        create.put("connectionId", connectionId);
        create.put("resourceType", resourceType);
        create.set("spec", spec);
        handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_MAPPING_CREATE)
                .handle(create, auth);
    }

    private void createOutboundTemplate(
            Map<String, io.framework.api.node.NodeHandler> handlers,
            String connectionId,
            String resourceType) {
        com.fasterxml.jackson.databind.node.ObjectNode create =
                JsonNodeFactory.instance.objectNode();
        create.put("connectionId", connectionId);
        create.put("resourceType", resourceType);
        create.put("method", "POST");
        create.put("path", "/v1/" + resourceType);
        create.set("headers", JsonNodeFactory.instance.objectNode());
        create.set("query", JsonNodeFactory.instance.objectNode());
        handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_CREATE)
                .handle(create, auth);
    }

    @Test
    void managesSyncResourceTemplatesWithoutSoftDefaults() {
        store.create(
                "demo.http.rest", "http.rest", "Demo", "secret:demo-http-rest", "demo.app", "{}");
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers();

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_CREATE)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("connectionId", "demo.http.rest")
                                    .put("resourceType", "order")
                                    .put("method", "POST"),
                            auth);
            throw new AssertionError("expected missing path");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("path"));
        }

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_LIST)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("connectionId", "demo.http.rest"),
                            auth);
            throw new AssertionError("expected missing limit");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("limit"));
        }

        com.fasterxml.jackson.databind.node.ObjectNode createInput =
                JsonNodeFactory.instance.objectNode();
        createInput.put("connectionId", "demo.http.rest");
        createInput.put("resourceType", "order");
        createInput.put("method", "POST");
        createInput.put("path", "/v1/orders");
        createInput.set("headers", JsonNodeFactory.instance.objectNode());
        createInput.set("query", JsonNodeFactory.instance.objectNode());
        var created =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_CREATE)
                        .handle(createInput, auth);
        assertEquals("POST", created.path("method").asText());
        assertEquals("/v1/orders", created.path("path").asText());
        assertEquals("{}", created.path("queryJson").asText());
        assertEquals(1L, created.path("revision").asLong());

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_CREATE)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("connectionId", "demo.http.rest")
                                    .put("resourceType", "sku")
                                    .put("method", "GET")
                                    .put("path", "/v1/skus")
                                    .set("headers", JsonNodeFactory.instance.objectNode()),
                            auth);
            throw new AssertionError("expected missing query");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("query"));
        }

        com.fasterxml.jackson.databind.node.ObjectNode updateInput =
                JsonNodeFactory.instance.objectNode();
        updateInput.put("connectionId", "demo.http.rest");
        updateInput.put("resourceType", "order");
        updateInput.put("method", "PUT");
        updateInput.put("path", "/v1/orders/{id}");
        updateInput.put("expectedRevision", 1);
        updateInput.set("headers", JsonNodeFactory.instance.objectNode().put("X-Api-Version", "1"));
        updateInput.set("query", JsonNodeFactory.instance.objectNode().put("page", "{page}"));
        var updated =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_UPDATE)
                        .handle(updateInput, auth);
        assertEquals("PUT", updated.path("method").asText());
        assertTrue(updated.path("queryJson").asText().contains("page"));
        assertEquals(2L, updated.path("revision").asLong());

        var got =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_GET)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest")
                                        .put("resourceType", "order"),
                                auth);
        assertTrue(got.path("found").asBoolean());
        assertEquals("/v1/orders/{id}", got.path("path").asText());

        var listed =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_LIST)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest")
                                        .put("limit", 20),
                                auth);
        assertEquals(1, listed.path("items").size());

        var deleted =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_DELETE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest")
                                        .put("resourceType", "order")
                                        .put("expectedRevision", 2),
                                auth);
        assertTrue(deleted.path("deleted").asBoolean());
        assertFalse(
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_RESOURCE_GET)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest")
                                        .put("resourceType", "order"),
                                auth)
                        .path("found")
                        .asBoolean());
    }

    @Test
    void managesSyncMappingsWithRequiredSpecArrays() {
        store.create(
                "demo.http.rest", "http.rest", "Demo", "secret:demo-http-rest", "demo.app", "{}");
        var handlers =
                contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY)
                        .handlers();

        try {
            handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_MAPPING_CREATE)
                    .handle(
                            JsonNodeFactory.instance
                                    .objectNode()
                                    .put("connectionId", "demo.http.rest")
                                    .put("resourceType", "order")
                                    .set("spec", JsonNodeFactory.instance.objectNode()),
                            auth);
            throw new AssertionError("expected invalid spec");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("request"));
        }

        com.fasterxml.jackson.databind.node.ObjectNode spec = JsonNodeFactory.instance.objectNode();
        spec.putArray("request")
                .addObject()
                .put("op", "copy")
                .put("from", "orderId")
                .put("to", "id");
        spec.putArray("response");
        com.fasterxml.jackson.databind.node.ObjectNode create =
                JsonNodeFactory.instance.objectNode();
        create.put("connectionId", "demo.http.rest");
        create.put("resourceType", "order");
        create.set("spec", spec);
        var created =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_MAPPING_CREATE)
                        .handle(create, auth);
        assertEquals(1L, created.path("revision").asLong());
        assertTrue(created.path("specJson").asText().contains("orderId"));

        var listed =
                handlers.get(IntegrationCenterPluginProvider.ACTION_SYNC_MAPPING_LIST)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("connectionId", "demo.http.rest")
                                        .put("limit", 10),
                                auth);
        assertEquals(1, listed.path("items").size());
    }

    private static final class InMemoryConnectorCatalog
            implements IntegrationConnectorCatalogAccess {
        private final ConcurrentHashMap<String, ConnectorType> byId = new ConcurrentHashMap<>();

        @Override
        public void register(String contributingPluginId, String connectorId, String displayName) {
            byId.put(
                    connectorId, new ConnectorType(connectorId, displayName, contributingPluginId));
        }

        @Override
        public void unregisterByPlugin(String contributingPluginId) {
            byId.entrySet()
                    .removeIf(
                            e -> e.getValue().contributingPluginId().equals(contributingPluginId));
        }

        @Override
        public List<ConnectorType> list() {
            return List.copyOf(byId.values());
        }

        @Override
        public Optional<ConnectorType> find(String connectorId) {
            return Optional.ofNullable(byId.get(connectorId));
        }

        @Override
        public boolean isRegistered(String connectorId) {
            return byId.containsKey(connectorId);
        }
    }

    private static final class InMemoryConnections implements IntegrationConnectionAccess {
        private final ConcurrentHashMap<String, Connection> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, WebhookEvent> webhooks = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, SyncJob> syncJobs = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, SyncResourceTemplate> syncResources =
                new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, SyncMapping> syncMappings =
                new ConcurrentHashMap<>();

        private static String connectionKey(String ownerAppCode, String connectionId) {
            return ownerAppCode + "\0" + connectionId;
        }

        private static String eventKey(String ownerAppCode, String eventId) {
            return ownerAppCode + "\0" + eventId;
        }

        private static String jobKey(String ownerAppCode, String jobId) {
            return ownerAppCode + "\0" + jobId;
        }

        private static String resourceKey(
                String ownerAppCode, String connectionId, String resourceType) {
            return ownerAppCode + "\0" + connectionId + "\0" + resourceType;
        }

        @Override
        public Connection create(
                String connectionId,
                String connectorId,
                String displayName,
                String secretRef,
                String ownerAppCode,
                String configJson) {
            String key = connectionKey(ownerAppCode, connectionId);
            if (rows.containsKey(key)) throw new IllegalStateException("Connection already exists");
            String config = configJson == null || configJson.isBlank() ? "{}" : configJson;
            Connection connection =
                    new Connection(
                            connectionId,
                            connectorId,
                            displayName,
                            secretRef,
                            ownerAppCode,
                            config,
                            "ACTIVE",
                            1L,
                            OffsetDateTime.now(),
                            OffsetDateTime.now());
            rows.put(key, connection);
            return connection;
        }

        @Override
        public Connection update(
                String connectionId,
                String displayName,
                String secretRef,
                String configJson,
                long expectedRevision,
                String ownerAppCode) {
            Connection current = rows.get(connectionKey(ownerAppCode, connectionId));
            if (current == null) throw new IllegalStateException("Connection not found");
            String config =
                    configJson == null || configJson.isBlank()
                            ? (current.configJson() == null ? "{}" : current.configJson())
                            : configJson;
            Connection next =
                    new Connection(
                            connectionId,
                            current.connectorId(),
                            displayName,
                            secretRef,
                            current.ownerAppCode(),
                            config,
                            "ACTIVE",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            rows.put(connectionKey(ownerAppCode, connectionId), next);
            return next;
        }

        @Override
        public Connection delete(String connectionId, long expectedRevision, String ownerAppCode) {
            String key = connectionKey(ownerAppCode, connectionId);
            Connection current = rows.get(key);
            if (current == null) throw new IllegalStateException("Connection not found");
            boolean hasAcceptedWebhook =
                    webhooks.values().stream()
                            .anyMatch(
                                    event ->
                                            connectionId.equals(event.connectionId())
                                                    && ownerAppCode.equals(event.ownerAppCode())
                                                    && WEBHOOK_ACCEPTED.equals(event.status()));
            boolean hasAcceptedSync =
                    syncJobs.values().stream()
                            .anyMatch(
                                    job ->
                                            connectionId.equals(job.connectionId())
                                                    && ownerAppCode.equals(job.ownerAppCode())
                                                    && SYNC_ACCEPTED.equals(job.status()));
            if (hasAcceptedWebhook || hasAcceptedSync)
                throw new IllegalStateException("Connection has ACCEPTED webhook or Sync work");
            rows.remove(key);
            return new Connection(
                    current.connectionId(),
                    current.connectorId(),
                    current.displayName(),
                    current.secretRef(),
                    current.ownerAppCode(),
                    current.configJson() == null ? "{}" : current.configJson(),
                    "DISABLED",
                    expectedRevision + 1,
                    current.createdAt(),
                    OffsetDateTime.now());
        }

        @Override
        public List<Connection> listActive() {
            return listActive(null);
        }

        @Override
        public List<Connection> listActive(String ownerAppCode) {
            return rows.values().stream()
                    .filter(
                            connection ->
                                    ownerAppCode == null
                                            || ownerAppCode.isBlank()
                                            || ownerAppCode.equals(connection.ownerAppCode()))
                    .collect(Collectors.toCollection(ArrayList::new));
        }

        @Override
        public Optional<Connection> findActive(String connectionId) {
            List<Connection> matches =
                    rows.values().stream()
                            .filter(connection -> connectionId.equals(connection.connectionId()))
                            .filter(connection -> "ACTIVE".equals(connection.status()))
                            .toList();
            if (matches.size() != 1) return Optional.empty();
            return Optional.of(matches.get(0));
        }

        @Override
        public Optional<Connection> findActive(String connectionId, String ownerAppCode) {
            if (ownerAppCode == null || ownerAppCode.isBlank()) return Optional.empty();
            return Optional.ofNullable(rows.get(connectionKey(ownerAppCode, connectionId)))
                    .filter(connection -> "ACTIVE".equals(connection.status()));
        }

        @Override
        public WebhookEvent appendAcceptedWebhook(
                String eventId, String connectionId, String ownerAppCode, String payloadJson) {
            if (findActive(connectionId, ownerAppCode).isEmpty())
                throw new IllegalArgumentException("connectionId not found or inactive");
            String key = eventKey(ownerAppCode, eventId);
            if (webhooks.containsKey(key))
                throw new IllegalStateException("Webhook event already exists");
            if (payloadJson == null || payloadJson.isBlank())
                throw new IllegalArgumentException("payloadJson is required");
            OffsetDateTime now = OffsetDateTime.now();
            WebhookEvent event =
                    new WebhookEvent(
                            eventId,
                            connectionId,
                            ownerAppCode,
                            payloadJson,
                            WEBHOOK_ACCEPTED,
                            1L,
                            now,
                            now);
            webhooks.put(key, event);
            return event;
        }

        @Override
        public WebhookSyncFanOut appendAcceptedWebhookWithInboundSync(
                String eventId,
                String connectionId,
                String ownerAppCode,
                String payloadJson,
                String resourceType) {
            if (resourceType == null || resourceType.isBlank())
                throw new IllegalArgumentException("resourceType is required");
            if (syncJobs.containsKey(jobKey(ownerAppCode, eventId)))
                throw new IllegalStateException("Sync job already exists");
            WebhookEvent webhook =
                    appendAcceptedWebhook(eventId, connectionId, ownerAppCode, payloadJson);
            SyncJob sync =
                    appendAcceptedSyncJob(
                            eventId,
                            connectionId,
                            ownerAppCode,
                            SYNC_DIRECTION_INBOUND,
                            resourceType,
                            payloadJson);
            return new WebhookSyncFanOut(webhook, sync);
        }

        @Override
        public Optional<WebhookEvent> findWebhook(String eventId, String ownerAppCode) {
            return Optional.ofNullable(webhooks.get(eventKey(ownerAppCode, eventId)));
        }

        @Override
        public List<WebhookEvent> listAcceptedWebhooks(
                String connectionId, String ownerAppCode, int limit) {
            if (limit < 1 || limit > 200)
                throw new IllegalArgumentException("limit must be between 1 and 200");
            return webhooks.values().stream()
                    .filter(event -> connectionId.equals(event.connectionId()))
                    .filter(event -> ownerAppCode.equals(event.ownerAppCode()))
                    .filter(event -> WEBHOOK_ACCEPTED.equals(event.status()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<WebhookEvent> listAcceptedWebhooks(int limit) {
            if (limit < 1 || limit > 500)
                throw new IllegalArgumentException("limit must be 1..500");
            return webhooks.values().stream()
                    .filter(event -> WEBHOOK_ACCEPTED.equals(event.status()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public WebhookEvent markWebhookCompleted(
                String eventId, String ownerAppCode, long expectedRevision) {
            return transitionWebhook(eventId, ownerAppCode, expectedRevision, WEBHOOK_COMPLETED);
        }

        @Override
        public WebhookEvent markWebhookFailed(
                String eventId, String ownerAppCode, long expectedRevision) {
            return transitionWebhook(eventId, ownerAppCode, expectedRevision, WEBHOOK_FAILED);
        }

        private WebhookEvent transitionWebhook(
                String eventId, String ownerAppCode, long expectedRevision, String toStatus) {
            String key = eventKey(ownerAppCode, eventId);
            WebhookEvent current = webhooks.get(key);
            if (current == null
                    || !WEBHOOK_ACCEPTED.equals(current.status())
                    || current.revision() != expectedRevision)
                throw new IllegalStateException("Webhook revision mismatch or not ACCEPTED");
            WebhookEvent next =
                    new WebhookEvent(
                            current.eventId(),
                            current.connectionId(),
                            current.ownerAppCode(),
                            current.payloadJson(),
                            toStatus,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            webhooks.put(key, next);
            return next;
        }

        @Override
        public SyncJob appendAcceptedSyncJob(
                String jobId,
                String connectionId,
                String ownerAppCode,
                String direction,
                String resourceType,
                String requestJson) {
            if (findActive(connectionId, ownerAppCode).isEmpty())
                throw new IllegalArgumentException("connectionId not found or inactive");
            String key = jobKey(ownerAppCode, jobId);
            if (syncJobs.containsKey(key))
                throw new IllegalStateException("Sync job already exists");
            OffsetDateTime now = OffsetDateTime.now();
            if (requestJson == null || requestJson.isBlank())
                throw new IllegalArgumentException("requestJson is required");
            SyncJob job =
                    new SyncJob(
                            jobId,
                            connectionId,
                            ownerAppCode,
                            direction,
                            resourceType,
                            requestJson,
                            SYNC_ACCEPTED,
                            null,
                            null,
                            1L,
                            now,
                            now);
            syncJobs.put(key, job);
            return job;
        }

        @Override
        public Optional<SyncJob> findSyncJob(String jobId, String ownerAppCode) {
            return Optional.ofNullable(syncJobs.get(jobKey(ownerAppCode, jobId)));
        }

        @Override
        public List<SyncJob> listAcceptedSyncJobs(
                String connectionId, String ownerAppCode, int limit) {
            if (limit < 1 || limit > 200)
                throw new IllegalArgumentException("limit must be between 1 and 200");
            return syncJobs.values().stream()
                    .filter(job -> connectionId.equals(job.connectionId()))
                    .filter(job -> ownerAppCode.equals(job.ownerAppCode()))
                    .filter(job -> SYNC_ACCEPTED.equals(job.status()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<SyncJob> listAcceptedSyncJobs(int limit) {
            if (limit < 1 || limit > 500)
                throw new IllegalArgumentException("limit must be 1..500");
            return syncJobs.values().stream()
                    .filter(job -> SYNC_ACCEPTED.equals(job.status()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public SyncJob markSyncCompleted(String jobId, String ownerAppCode, long expectedRevision) {
            return transition(jobId, ownerAppCode, expectedRevision, SYNC_COMPLETED);
        }

        @Override
        public SyncJob markSyncFailed(String jobId, String ownerAppCode, long expectedRevision) {
            return transition(jobId, ownerAppCode, expectedRevision, SYNC_FAILED);
        }

        private SyncJob transition(
                String jobId, String ownerAppCode, long expectedRevision, String toStatus) {
            String key = jobKey(ownerAppCode, jobId);
            SyncJob current = syncJobs.get(key);
            if (current == null
                    || !SYNC_ACCEPTED.equals(current.status())
                    || current.revision() != expectedRevision)
                throw new IllegalStateException("Sync job revision mismatch or not ACCEPTED");
            SyncJob next =
                    new SyncJob(
                            current.jobId(),
                            current.connectionId(),
                            current.ownerAppCode(),
                            current.direction(),
                            current.resourceType(),
                            current.requestJson(),
                            toStatus,
                            current.httpStatus(),
                            current.responseJson(),
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            syncJobs.put(key, next);
            return next;
        }

        @Override
        public SyncResourceTemplate createSyncResource(
                String connectionId,
                String ownerAppCode,
                String resourceType,
                String method,
                String path,
                String headersJson,
                String queryJson) {
            if (findActive(connectionId, ownerAppCode).isEmpty())
                throw new IllegalArgumentException("connectionId not found or inactive");
            if (headersJson == null || headersJson.isBlank())
                throw new IllegalArgumentException("headersJson is required");
            if (queryJson == null || queryJson.isBlank())
                throw new IllegalArgumentException("queryJson is required");
            String key = resourceKey(ownerAppCode, connectionId, resourceType);
            if (syncResources.containsKey(key))
                throw new IllegalStateException("Sync resource template already exists");
            OffsetDateTime now = OffsetDateTime.now();
            SyncResourceTemplate template =
                    new SyncResourceTemplate(
                            connectionId,
                            resourceType,
                            method,
                            path,
                            headersJson,
                            queryJson,
                            1L,
                            now,
                            now);
            syncResources.put(key, template);
            return template;
        }

        @Override
        public SyncResourceTemplate updateSyncResource(
                String connectionId,
                String ownerAppCode,
                String resourceType,
                String method,
                String path,
                String headersJson,
                String queryJson,
                long expectedRevision) {
            if (headersJson == null || headersJson.isBlank())
                throw new IllegalArgumentException("headersJson is required");
            if (queryJson == null || queryJson.isBlank())
                throw new IllegalArgumentException("queryJson is required");
            String key = resourceKey(ownerAppCode, connectionId, resourceType);
            SyncResourceTemplate current = syncResources.get(key);
            if (current == null || current.revision() != expectedRevision)
                throw new IllegalStateException(
                        "Sync resource template revision mismatch or missing");
            SyncResourceTemplate next =
                    new SyncResourceTemplate(
                            connectionId,
                            resourceType,
                            method,
                            path,
                            headersJson,
                            queryJson,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            syncResources.put(key, next);
            return next;
        }

        @Override
        public SyncJob finishSyncWithHttp(
                String jobId,
                String ownerAppCode,
                long expectedRevision,
                String toStatus,
                int httpStatus,
                String responseJson) {
            String key = jobKey(ownerAppCode, jobId);
            SyncJob current = syncJobs.get(key);
            if (current == null
                    || !SYNC_ACCEPTED.equals(current.status())
                    || current.revision() != expectedRevision)
                throw new IllegalStateException("Sync job revision mismatch or not ACCEPTED");
            SyncJob next =
                    new SyncJob(
                            current.jobId(),
                            current.connectionId(),
                            current.ownerAppCode(),
                            current.direction(),
                            current.resourceType(),
                            current.requestJson(),
                            toStatus,
                            httpStatus,
                            responseJson,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            syncJobs.put(key, next);
            return next;
        }

        @Override
        public SyncJob finishInboundSyncMapped(
                String jobId, String ownerAppCode, long expectedRevision, String responseJson) {
            String key = jobKey(ownerAppCode, jobId);
            SyncJob current = syncJobs.get(key);
            if (current == null
                    || !SYNC_ACCEPTED.equals(current.status())
                    || !SYNC_DIRECTION_INBOUND.equals(current.direction())
                    || current.revision() != expectedRevision)
                throw new IllegalStateException(
                        "Sync job revision mismatch, not ACCEPTED, or not INBOUND");
            SyncJob next =
                    new SyncJob(
                            current.jobId(),
                            current.connectionId(),
                            current.ownerAppCode(),
                            current.direction(),
                            current.resourceType(),
                            current.requestJson(),
                            SYNC_COMPLETED,
                            null,
                            responseJson,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            syncJobs.put(key, next);
            return next;
        }

        @Override
        public void deleteSyncResource(
                String connectionId,
                String ownerAppCode,
                String resourceType,
                long expectedRevision) {
            rejectCatalogDeleteWithAcceptedSync(connectionId, ownerAppCode, resourceType);
            String key = resourceKey(ownerAppCode, connectionId, resourceType);
            SyncResourceTemplate current = syncResources.get(key);
            if (current == null || current.revision() != expectedRevision)
                throw new IllegalStateException(
                        "Sync resource template revision mismatch or missing");
            syncResources.remove(key);
        }

        @Override
        public Optional<SyncResourceTemplate> findSyncResource(
                String connectionId, String ownerAppCode, String resourceType) {
            return Optional.ofNullable(
                    syncResources.get(resourceKey(ownerAppCode, connectionId, resourceType)));
        }

        @Override
        public List<SyncResourceTemplate> listSyncResources(
                String connectionId, String ownerAppCode, int limit) {
            if (limit < 1 || limit > 200)
                throw new IllegalArgumentException("limit must be between 1 and 200");
            return syncResources.entrySet().stream()
                    .filter(
                            entry ->
                                    entry.getKey()
                                            .startsWith(ownerAppCode + "\0" + connectionId + "\0"))
                    .map(Map.Entry::getValue)
                    .limit(limit)
                    .toList();
        }

        @Override
        public SyncMapping createSyncMapping(
                String connectionId, String ownerAppCode, String resourceType, String specJson) {
            if (findActive(connectionId, ownerAppCode).isEmpty())
                throw new IllegalArgumentException("connectionId not found or inactive");
            if (specJson == null || specJson.isBlank())
                throw new IllegalArgumentException("specJson is required");
            String key = resourceKey(ownerAppCode, connectionId, resourceType);
            if (syncMappings.containsKey(key))
                throw new IllegalStateException("Sync mapping already exists");
            OffsetDateTime now = OffsetDateTime.now();
            SyncMapping mapping =
                    new SyncMapping(connectionId, resourceType, specJson, 1L, now, now);
            syncMappings.put(key, mapping);
            return mapping;
        }

        @Override
        public SyncMapping updateSyncMapping(
                String connectionId,
                String ownerAppCode,
                String resourceType,
                String specJson,
                long expectedRevision) {
            String key = resourceKey(ownerAppCode, connectionId, resourceType);
            SyncMapping current = syncMappings.get(key);
            if (current == null || current.revision() != expectedRevision)
                throw new IllegalStateException("Sync mapping revision mismatch or missing");
            SyncMapping next =
                    new SyncMapping(
                            connectionId,
                            resourceType,
                            specJson,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            syncMappings.put(key, next);
            return next;
        }

        @Override
        public void deleteSyncMapping(
                String connectionId,
                String ownerAppCode,
                String resourceType,
                long expectedRevision) {
            rejectCatalogDeleteWithAcceptedSync(connectionId, ownerAppCode, resourceType);
            String key = resourceKey(ownerAppCode, connectionId, resourceType);
            SyncMapping current = syncMappings.get(key);
            if (current == null || current.revision() != expectedRevision)
                throw new IllegalStateException("Sync mapping revision mismatch or missing");
            syncMappings.remove(key);
        }

        private void rejectCatalogDeleteWithAcceptedSync(
                String connectionId, String ownerAppCode, String resourceType) {
            boolean hasAccepted =
                    syncJobs.values().stream()
                            .anyMatch(
                                    job ->
                                            connectionId.equals(job.connectionId())
                                                    && ownerAppCode.equals(job.ownerAppCode())
                                                    && resourceType.equals(job.resourceType())
                                                    && SYNC_ACCEPTED.equals(job.status()));
            if (hasAccepted) throw new IllegalStateException("Sync catalog has ACCEPTED Sync work");
        }

        @Override
        public Optional<SyncMapping> findSyncMapping(
                String connectionId, String ownerAppCode, String resourceType) {
            return Optional.ofNullable(
                    syncMappings.get(resourceKey(ownerAppCode, connectionId, resourceType)));
        }

        @Override
        public List<SyncMapping> listSyncMappings(
                String connectionId, String ownerAppCode, int limit) {
            if (limit < 1 || limit > 200)
                throw new IllegalArgumentException("limit must be between 1 and 200");
            return syncMappings.entrySet().stream()
                    .filter(
                            entry ->
                                    entry.getKey()
                                            .startsWith(ownerAppCode + "\0" + connectionId + "\0"))
                    .map(Map.Entry::getValue)
                    .limit(limit)
                    .toList();
        }
    }
}
