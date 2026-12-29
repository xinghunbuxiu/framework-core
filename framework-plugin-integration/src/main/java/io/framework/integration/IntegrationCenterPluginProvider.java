package io.framework.integration;

import static io.framework.integration.IntegrationCenterDtos.ConnectionCreateRequest;
import static io.framework.integration.IntegrationCenterDtos.ConnectionDeleteRequest;
import static io.framework.integration.IntegrationCenterDtos.ConnectionGetRequest;
import static io.framework.integration.IntegrationCenterDtos.ConnectionGetResponse;
import static io.framework.integration.IntegrationCenterDtos.ConnectionInvokeRequest;
import static io.framework.integration.IntegrationCenterDtos.ConnectionInvokeResponse;
import static io.framework.integration.IntegrationCenterDtos.ConnectionListResponse;
import static io.framework.integration.IntegrationCenterDtos.ConnectionUpdateRequest;
import static io.framework.integration.IntegrationCenterDtos.ConnectionView;
import static io.framework.integration.IntegrationCenterDtos.ConnectorGetRequest;
import static io.framework.integration.IntegrationCenterDtos.ConnectorGetResponse;
import static io.framework.integration.IntegrationCenterDtos.ConnectorListResponse;
import static io.framework.integration.IntegrationCenterDtos.ConnectorView;
import static io.framework.integration.IntegrationCenterDtos.WebhookAcceptRequest;
import static io.framework.integration.IntegrationCenterDtos.WebhookAcceptResponse;
import static io.framework.integration.IntegrationCenterDtos.WebhookEventView;
import static io.framework.integration.IntegrationCenterDtos.WebhookFailRequest;
import static io.framework.integration.IntegrationCenterDtos.WebhookGetRequest;
import static io.framework.integration.IntegrationCenterDtos.WebhookGetResponse;
import static io.framework.integration.IntegrationCenterDtos.WebhookListAcceptedRequest;
import static io.framework.integration.IntegrationCenterDtos.WebhookListResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.integration.IntegrationConnectorCatalogAccess;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 集成中心：通过 Framework SPI 提供 CONNECTOR 目录与 CONNECTION 生命周期。 Gate DTO 由 record 映射生成，禁止手写 JSON 字段名字面量。
 */
public final class IntegrationCenterPluginProvider implements FrameworkPluginProvider {

    @Override
    public java.util.Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of(
                io.framework.integration.internal.IntegrationPluginRuntimeConfiguration.class);
    }

    public static final String PLUGIN_ID = "io.framework.integration";

    public static final String SERVICE_CONNECTION_STORE = IntegrationConnectionAccess.SERVICE_ID;

    public static final String SERVICE_SECRET_MATERIAL = "framework.secret.material";

    public static final String CONNECTOR_HTTP_REST =
            io.framework.integration.internal.FirstPartyConnectorContributionLifecycle
                    .CONNECTOR_HTTP_REST;

    public static final String CONNECTOR_CONTRIBUTION_KEY = "connector";

    public static final String CONNECTOR_NODE_TYPE = "APP.io.framework.integration/CONNECTOR";

    public static final String ACTION_CONNECTOR_LIST = "integration.connector.list";

    public static final String ACTION_CONNECTOR_GET = "integration.connector.get";

    public static final String CONNECTION_CONTRIBUTION_KEY = "connection";

    public static final String CONNECTION_NODE_TYPE = "APP.io.framework.integration/CONNECTION";

    public static final String ACTION_CONNECTION_LIST = "integration.connection.list";

    public static final String ACTION_CONNECTION_GET = "integration.connection.get";

    public static final String ACTION_CONNECTION_CREATE = "integration.connection.create";

    public static final String ACTION_CONNECTION_UPDATE = "integration.connection.update";

    public static final String ACTION_CONNECTION_DELETE = "integration.connection.delete";

    public static final String ACTION_CONNECTION_INVOKE = "integration.connection.invoke";

    public static final String ACTION_WEBHOOK_ACCEPT = "integration.connection.webhook.accept";

    public static final String ACTION_WEBHOOK_GET = "integration.connection.webhook.get";

    public static final String ACTION_WEBHOOK_LIST_ACCEPTED =
            "integration.connection.webhook.list-accepted";

    public static final String ACTION_WEBHOOK_FAIL = "integration.connection.webhook.fail";

    public static final String ACTION_SYNC_ACCEPT = "integration.connection.sync.accept";

    public static final String ACTION_SYNC_GET = "integration.connection.sync.get";

    public static final String ACTION_SYNC_LIST_ACCEPTED =
            "integration.connection.sync.list-accepted";

    public static final String ACTION_SYNC_FAIL = "integration.connection.sync.fail";

    public static final String ACTION_SYNC_RESOURCE_CREATE =
            "integration.connection.sync.resource.create";

    public static final String ACTION_SYNC_RESOURCE_UPDATE =
            "integration.connection.sync.resource.update";

    public static final String ACTION_SYNC_RESOURCE_DELETE =
            "integration.connection.sync.resource.delete";

    public static final String ACTION_SYNC_RESOURCE_GET =
            "integration.connection.sync.resource.get";

    public static final String ACTION_SYNC_RESOURCE_LIST =
            "integration.connection.sync.resource.list";

    public static final String ACTION_SYNC_EXECUTE = "integration.connection.sync.execute";

    public static final String ACTION_SYNC_MAPPING_CREATE =
            "integration.connection.sync.mapping.create";

    public static final String ACTION_SYNC_MAPPING_UPDATE =
            "integration.connection.sync.mapping.update";

    public static final String ACTION_SYNC_MAPPING_DELETE =
            "integration.connection.sync.mapping.delete";

    public static final String ACTION_SYNC_MAPPING_GET = "integration.connection.sync.mapping.get";

    public static final String ACTION_SYNC_MAPPING_LIST =
            "integration.connection.sync.mapping.list";

    public static final String SERVICE_CONNECTOR_CATALOG =
            "framework.integration.connector-catalog";

    private final ObjectMapper mapper = new ObjectMapper();

    private final HttpRestInvoker httpRestInvoker;

    private PluginContext pluginContext;

    public IntegrationCenterPluginProvider() {
        this(new HttpRestInvoker());
    }

    IntegrationCenterPluginProvider(HttpRestInvoker httpRestInvoker) {
        this.httpRestInvoker = Objects.requireNonNull(httpRestInvoker, "httpRestInvoker");
    }

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public void start(PluginContext context) {
        // http.rest is registered by Host FirstPartyConnectorContributionLifecycle on ACTIVE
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
                        CONNECTOR_CONTRIBUTION_KEY,
                        Map.of(
                                ACTION_CONNECTOR_LIST,
                                this::listConnectors,
                                ACTION_CONNECTOR_GET,
                                this::getConnector)),
                new NodeContribution(
                        CONNECTION_CONTRIBUTION_KEY,
                        Map.ofEntries(
                                Map.entry(ACTION_CONNECTION_LIST, this::listConnections),
                                Map.entry(ACTION_CONNECTION_GET, this::getConnection),
                                Map.entry(ACTION_CONNECTION_CREATE, this::createConnection),
                                Map.entry(ACTION_CONNECTION_UPDATE, this::updateConnection),
                                Map.entry(ACTION_CONNECTION_DELETE, this::deleteConnection),
                                Map.entry(ACTION_CONNECTION_INVOKE, this::invokeConnection),
                                Map.entry(ACTION_WEBHOOK_ACCEPT, this::acceptWebhook),
                                Map.entry(ACTION_WEBHOOK_GET, this::getWebhook),
                                Map.entry(ACTION_WEBHOOK_LIST_ACCEPTED, this::listAcceptedWebhooks),
                                Map.entry(ACTION_WEBHOOK_FAIL, this::failWebhook),
                                Map.entry(ACTION_SYNC_ACCEPT, syncHandlers()::acceptSync),
                                Map.entry(ACTION_SYNC_GET, syncHandlers()::getSync),
                                Map.entry(
                                        ACTION_SYNC_LIST_ACCEPTED,
                                        syncHandlers()::listAcceptedSyncJobs),
                                Map.entry(ACTION_SYNC_FAIL, syncHandlers()::failSync),
                                Map.entry(
                                        ACTION_SYNC_RESOURCE_CREATE,
                                        syncHandlers()::createSyncResource),
                                Map.entry(
                                        ACTION_SYNC_RESOURCE_UPDATE,
                                        syncHandlers()::updateSyncResource),
                                Map.entry(
                                        ACTION_SYNC_RESOURCE_DELETE,
                                        syncHandlers()::deleteSyncResource),
                                Map.entry(
                                        ACTION_SYNC_RESOURCE_GET, syncHandlers()::getSyncResource),
                                Map.entry(
                                        ACTION_SYNC_RESOURCE_LIST,
                                        syncHandlers()::listSyncResources),
                                Map.entry(
                                        ACTION_SYNC_MAPPING_CREATE,
                                        syncHandlers()::createSyncMapping),
                                Map.entry(
                                        ACTION_SYNC_MAPPING_UPDATE,
                                        syncHandlers()::updateSyncMapping),
                                Map.entry(
                                        ACTION_SYNC_MAPPING_DELETE,
                                        syncHandlers()::deleteSyncMapping),
                                Map.entry(ACTION_SYNC_MAPPING_GET, syncHandlers()::getSyncMapping),
                                Map.entry(
                                        ACTION_SYNC_MAPPING_LIST, syncHandlers()::listSyncMappings),
                                Map.entry(ACTION_SYNC_EXECUTE, syncHandlers()::executeSync))));
    }

    private JsonNode listConnectors(JsonNode input, AuthenticatedContext context) {
        List<ConnectorView> items =
                connectorCatalog().list().stream().map(ConnectorView::from).toList();
        return mapper.valueToTree(new ConnectorListResponse(items));
    }

    private JsonNode getConnector(JsonNode input, AuthenticatedContext context) {
        ConnectorGetRequest request = syncHandlers().read(input, ConnectorGetRequest.class);
        return connectorCatalog()
                .find(request.connectorId())
                .<JsonNode>map(
                        connector -> mapper.valueToTree(ConnectorGetResponse.found(connector)))
                .orElseGet(() -> mapper.valueToTree(ConnectorGetResponse.missing()));
    }

    private JsonNode listConnections(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        List<ConnectionView> items =
                syncHandlers().connections().listActive(owner).stream()
                        .map(ConnectionView::from)
                        .toList();
        return mapper.valueToTree(new ConnectionListResponse(items));
    }

    private JsonNode getConnection(JsonNode input, AuthenticatedContext context) {
        ConnectionGetRequest request = syncHandlers().read(input, ConnectionGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return syncHandlers()
                .connections()
                .findActive(request.connectionId(), owner)
                .<JsonNode>map(
                        connection -> mapper.valueToTree(ConnectionGetResponse.found(connection)))
                .orElseGet(() -> mapper.valueToTree(ConnectionGetResponse.missing()));
    }

    private JsonNode createConnection(JsonNode input, AuthenticatedContext context) {
        ConnectionCreateRequest request = syncHandlers().read(input, ConnectionCreateRequest.class);
        String owner = AppScope.resolveOwnerAppCode(request.ownerAppCode());
        requireKnownConnector(request.connectorId());
        syncHandlers().secrets().assertUsableByOwnerApp(request.secretRef(), owner);
        return mapper.valueToTree(
                ConnectionView.from(
                        syncHandlers()
                                .connections()
                                .create(
                                        request.connectionId(),
                                        request.connectorId(),
                                        request.displayName(),
                                        request.secretRef(),
                                        owner,
                                        blankToObjectJson(request.configJson()))));
    }

    private JsonNode updateConnection(JsonNode input, AuthenticatedContext context) {
        ConnectionUpdateRequest request = syncHandlers().read(input, ConnectionUpdateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        IntegrationConnectionAccess.Connection current =
                syncHandlers().requireOwnedConnection(request.connectionId(), owner);
        syncHandlers()
                .secrets()
                .assertUsableByOwnerApp(request.secretRef(), current.ownerAppCode());
        String config =
                request.configJson() == null || request.configJson().isBlank()
                        ? current.configJson()
                        : request.configJson();
        return mapper.valueToTree(
                ConnectionView.from(
                        syncHandlers()
                                .connections()
                                .update(
                                        request.connectionId(),
                                        request.displayName(),
                                        request.secretRef(),
                                        blankToObjectJson(config),
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode deleteConnection(JsonNode input, AuthenticatedContext context) {
        ConnectionDeleteRequest request = syncHandlers().read(input, ConnectionDeleteRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        syncHandlers().requireOwnedConnection(request.connectionId(), owner);
        return mapper.valueToTree(
                ConnectionView.from(
                        syncHandlers()
                                .connections()
                                .delete(
                                        request.connectionId(),
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode invokeConnection(JsonNode input, AuthenticatedContext context) {
        ConnectionInvokeRequest request = syncHandlers().read(input, ConnectionInvokeRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        IntegrationConnectionAccess.Connection connection =
                syncHandlers().requireOwnedConnection(request.connectionId(), owner);
        if (!CONNECTOR_HTTP_REST.equals(connection.connectorId()))
            throw new IllegalArgumentException("Invoke is only supported for connector http.rest");
        SecretMaterialAccess secrets = syncHandlers().secrets();
        HttpRestCredential credential =
                HttpRestCredential.parse(
                        secrets.resolvePlaintextForOwner(
                                connection.secretRef(), connection.ownerAppCode()));
        HttpRestInvoker.Result result =
                httpRestInvoker.invoke(
                        credential,
                        request.method(),
                        request.path(),
                        request.query(),
                        request.headers(),
                        request.body(),
                        request.contentType());
        return mapper.valueToTree(
                new ConnectionInvokeResponse(
                        result.statusCode(),
                        result.contentType(),
                        result.body(),
                        result.truncated(),
                        result.elapsedMillis()));
    }

    private JsonNode acceptWebhook(JsonNode input, AuthenticatedContext context) {
        WebhookAcceptRequest request = syncHandlers().read(input, WebhookAcceptRequest.class);
        if (request.eventId() == null || request.eventId().isBlank())
            throw new IllegalArgumentException("eventId is required");
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.payload() == null
                || request.payload().isNull()
                || !request.payload().isObject())
            throw new IllegalArgumentException("payload must be a JSON object");
        if (request.enqueueSync() == null)
            throw new IllegalArgumentException("enqueueSync is required");
        String owner = AppScope.requireOwnerAppCode();
        IntegrationConnectionAccess.Connection connection =
                syncHandlers().requireOwnedConnection(request.connectionId(), owner);
        String eventId = request.eventId().trim();
        String payloadJson = request.payload().toString();
        SecretMaterialAccess secrets = syncHandlers().secrets();
        HttpRestCredential credential =
                HttpRestCredential.parse(
                        secrets.resolvePlaintextForOwner(
                                connection.secretRef(), connection.ownerAppCode()));
        WebhookHmac.verifyOrThrow(credential.webhookHmacSecret(), payloadJson, request.signature());
        WebhookTimestamp.verifyOrThrow(
                credential.webhookHmacSecret(), request.timestampEpochSeconds(), 300);
        // ADR-0164: eventId is APP-local; foreign rows are invisible via findWebhook(eventId,
        // owner).
        var existing = syncHandlers().connections().findWebhook(eventId, owner);
        if (existing.isPresent()) {
            IntegrationConnectionAccess.WebhookEvent prior = existing.get();
            return mapper.valueToTree(
                    new WebhookAcceptResponse(
                            true,
                            prior.eventId(),
                            prior.connectionId(),
                            prior.status(),
                            false,
                            null,
                            true));
        }
        if (request.enqueueSync()) {
            if (request.resourceType() == null || request.resourceType().isBlank())
                throw new IllegalArgumentException(
                        "resourceType is required when enqueueSync is true");
            String resourceType = request.resourceType().trim();
            syncHandlers().requireSyncMapping(request.connectionId().trim(), owner, resourceType);
            IntegrationConnectionAccess.WebhookSyncFanOut fanOut =
                    syncHandlers()
                            .connections()
                            .appendAcceptedWebhookWithInboundSync(
                                    eventId,
                                    request.connectionId().trim(),
                                    owner,
                                    payloadJson,
                                    resourceType);
            return mapper.valueToTree(
                    new WebhookAcceptResponse(
                            true,
                            fanOut.webhook().eventId(),
                            fanOut.webhook().connectionId(),
                            fanOut.webhook().status(),
                            true,
                            fanOut.syncJob().jobId(),
                            false));
        }
        IntegrationConnectionAccess.WebhookEvent stored =
                syncHandlers()
                        .connections()
                        .appendAcceptedWebhook(
                                eventId, request.connectionId().trim(), owner, payloadJson);
        return mapper.valueToTree(
                new WebhookAcceptResponse(
                        true,
                        stored.eventId(),
                        stored.connectionId(),
                        stored.status(),
                        false,
                        null,
                        false));
    }

    private JsonNode getWebhook(JsonNode input, AuthenticatedContext context) {
        WebhookGetRequest request = syncHandlers().read(input, WebhookGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return syncHandlers()
                .connections()
                .findWebhook(request.eventId(), owner)
                .<JsonNode>map(event -> mapper.valueToTree(WebhookGetResponse.found(event)))
                .orElseGet(() -> mapper.valueToTree(WebhookGetResponse.missing()));
    }

    private JsonNode listAcceptedWebhooks(JsonNode input, AuthenticatedContext context) {
        WebhookListAcceptedRequest request =
                syncHandlers().read(input, WebhookListAcceptedRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.limit() == null || request.limit() < 1 || request.limit() > 200)
            throw new IllegalArgumentException("limit must be between 1 and 200");
        String owner = AppScope.requireOwnerAppCode();
        syncHandlers().requireOwnedConnection(request.connectionId(), owner);
        List<WebhookEventView> items =
                syncHandlers()
                        .connections()
                        .listAcceptedWebhooks(request.connectionId().trim(), owner, request.limit())
                        .stream()
                        .map(WebhookEventView::from)
                        .toList();
        return mapper.valueToTree(new WebhookListResponse(items));
    }

    private JsonNode failWebhook(JsonNode input, AuthenticatedContext context) {
        WebhookFailRequest request = syncHandlers().read(input, WebhookFailRequest.class);
        if (request.eventId() == null || request.eventId().isBlank())
            throw new IllegalArgumentException("eventId is required");
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String owner = AppScope.requireOwnerAppCode();
        IntegrationConnectionAccess.WebhookEvent current =
                syncHandlers()
                        .connections()
                        .findWebhook(request.eventId().trim(), owner)
                        .orElseThrow(() -> new IllegalArgumentException("Webhook event not found"));
        IntegrationConnectionAccess.WebhookEvent failed =
                syncHandlers()
                        .connections()
                        .markWebhookFailed(current.eventId(), owner, request.expectedRevision());
        return mapper.valueToTree(WebhookEventView.from(failed));
    }

    private void requireKnownConnector(String connectorId) {
        if (!connectorCatalog().isRegistered(connectorId))
            throw new IllegalArgumentException("Unknown connectorId");
    }

    private IntegrationConnectorCatalogAccess connectorCatalog() {
        return pluginContext.service(
                SERVICE_CONNECTOR_CATALOG, IntegrationConnectorCatalogAccess.class);
    }

    private static String blankToObjectJson(String configJson) {
        if (configJson == null || configJson.isBlank()) return "{}";
        return configJson.trim();
    }

    private IntegrationSyncHandlers syncHandlers() {
        return new IntegrationSyncHandlers(mapper, httpRestInvoker, pluginContext);
    }
}
