package io.framework.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.app.CallerApps;
import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.integration.IntegrationConnectorCatalogAccess;
import io.framework.api.integration.SyncFieldMapper;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 集成中心：通过 Framework SPI 提供 CONNECTOR 目录与 CONNECTION 生命周期。
 * Gate DTO 由 record 映射生成，禁止手写 JSON 字段名字面量。
 */
public final class IntegrationCenterPluginProvider implements FrameworkPluginProvider {
    public static final String PLUGIN_ID = "io.framework.integration";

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
    public static final String ACTION_WEBHOOK_LIST_ACCEPTED = "integration.connection.webhook.list-accepted";
    public static final String ACTION_WEBHOOK_FAIL = "integration.connection.webhook.fail";
    public static final String ACTION_SYNC_ACCEPT = "integration.connection.sync.accept";
    public static final String ACTION_SYNC_GET = "integration.connection.sync.get";
    public static final String ACTION_SYNC_LIST_ACCEPTED = "integration.connection.sync.list-accepted";
    public static final String ACTION_SYNC_FAIL = "integration.connection.sync.fail";
    public static final String ACTION_SYNC_RESOURCE_CREATE = "integration.connection.sync.resource.create";
    public static final String ACTION_SYNC_RESOURCE_UPDATE = "integration.connection.sync.resource.update";
    public static final String ACTION_SYNC_RESOURCE_DELETE = "integration.connection.sync.resource.delete";
    public static final String ACTION_SYNC_RESOURCE_GET = "integration.connection.sync.resource.get";
    public static final String ACTION_SYNC_RESOURCE_LIST = "integration.connection.sync.resource.list";
    public static final String ACTION_SYNC_EXECUTE = "integration.connection.sync.execute";
    public static final String ACTION_SYNC_MAPPING_CREATE = "integration.connection.sync.mapping.create";
    public static final String ACTION_SYNC_MAPPING_UPDATE = "integration.connection.sync.mapping.update";
    public static final String ACTION_SYNC_MAPPING_DELETE = "integration.connection.sync.mapping.delete";
    public static final String ACTION_SYNC_MAPPING_GET = "integration.connection.sync.mapping.get";
    public static final String ACTION_SYNC_MAPPING_LIST = "integration.connection.sync.mapping.list";

    public static final String SERVICE_SECRET_MATERIAL = "framework.secret.material";
    public static final String SERVICE_CONNECTION_STORE = "framework.integration.connection";
    public static final String SERVICE_CONNECTOR_CATALOG = "framework.integration.connector-catalog";
    public static final String CONNECTOR_HTTP_REST = "http.rest";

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
            new NodeContribution(CONNECTOR_CONTRIBUTION_KEY, Map.of(
                ACTION_CONNECTOR_LIST, this::listConnectors,
                ACTION_CONNECTOR_GET, this::getConnector)),
            new NodeContribution(CONNECTION_CONTRIBUTION_KEY, Map.ofEntries(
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
                Map.entry(ACTION_SYNC_ACCEPT, this::acceptSync),
                Map.entry(ACTION_SYNC_GET, this::getSync),
                Map.entry(ACTION_SYNC_LIST_ACCEPTED, this::listAcceptedSyncJobs),
                Map.entry(ACTION_SYNC_FAIL, this::failSync),
                Map.entry(ACTION_SYNC_RESOURCE_CREATE, this::createSyncResource),
                Map.entry(ACTION_SYNC_RESOURCE_UPDATE, this::updateSyncResource),
                Map.entry(ACTION_SYNC_RESOURCE_DELETE, this::deleteSyncResource),
                Map.entry(ACTION_SYNC_RESOURCE_GET, this::getSyncResource),
                Map.entry(ACTION_SYNC_RESOURCE_LIST, this::listSyncResources),
                Map.entry(ACTION_SYNC_MAPPING_CREATE, this::createSyncMapping),
                Map.entry(ACTION_SYNC_MAPPING_UPDATE, this::updateSyncMapping),
                Map.entry(ACTION_SYNC_MAPPING_DELETE, this::deleteSyncMapping),
                Map.entry(ACTION_SYNC_MAPPING_GET, this::getSyncMapping),
                Map.entry(ACTION_SYNC_MAPPING_LIST, this::listSyncMappings),
                Map.entry(ACTION_SYNC_EXECUTE, this::executeSync)))
        );
    }

    private JsonNode listConnectors(JsonNode input, AuthenticatedContext context) {
        List<ConnectorView> items = connectorCatalog().list().stream()
            .map(ConnectorView::from)
            .toList();
        return mapper.valueToTree(new ConnectorListResponse(items));
    }

    private JsonNode getConnector(JsonNode input, AuthenticatedContext context) {
        ConnectorGetRequest request = read(input, ConnectorGetRequest.class);
        return connectorCatalog().find(request.connectorId())
            .<JsonNode>map(connector -> mapper.valueToTree(ConnectorGetResponse.found(connector)))
            .orElseGet(() -> mapper.valueToTree(ConnectorGetResponse.missing()));
    }

    private JsonNode listConnections(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        List<ConnectionView> items = connections().listActive(owner).stream()
            .map(ConnectionView::from)
            .toList();
        return mapper.valueToTree(new ConnectionListResponse(items));
    }

    private JsonNode getConnection(JsonNode input, AuthenticatedContext context) {
        ConnectionGetRequest request = read(input, ConnectionGetRequest.class);
        String owner = CallerApps.require(context).ownerAppCode();
        return connections().findActive(request.connectionId(), owner)
            .<JsonNode>map(connection -> mapper.valueToTree(ConnectionGetResponse.found(connection)))
            .orElseGet(() -> mapper.valueToTree(ConnectionGetResponse.missing()));
    }

    private JsonNode createConnection(JsonNode input, AuthenticatedContext context) {
        ConnectionCreateRequest request = read(input, ConnectionCreateRequest.class);
        String owner = CallerApps.requireOwnerAppCode(context, request.ownerAppCode());
        requireKnownConnector(request.connectorId());
        secrets().assertUsableByOwnerApp(request.secretRef(), owner);
        return mapper.valueToTree(ConnectionView.from(connections().create(
            request.connectionId(),
            request.connectorId(),
            request.displayName(),
            request.secretRef(),
            owner,
            blankToObjectJson(request.configJson()))));
    }

    private JsonNode updateConnection(JsonNode input, AuthenticatedContext context) {
        ConnectionUpdateRequest request = read(input, ConnectionUpdateRequest.class);
        String owner = CallerApps.require(context).ownerAppCode();
        IntegrationConnectionAccess.Connection current = requireOwnedConnection(request.connectionId(), owner);
        secrets().assertUsableByOwnerApp(request.secretRef(), current.ownerAppCode());
        String config = request.configJson() == null || request.configJson().isBlank()
            ? current.configJson()
            : request.configJson();
        return mapper.valueToTree(ConnectionView.from(connections().update(
            request.connectionId(),
            request.displayName(),
            request.secretRef(),
            blankToObjectJson(config),
            request.expectedRevision(),
            owner)));
    }

    private JsonNode deleteConnection(JsonNode input, AuthenticatedContext context) {
        ConnectionDeleteRequest request = read(input, ConnectionDeleteRequest.class);
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        return mapper.valueToTree(ConnectionView.from(connections().delete(
            request.connectionId(),
            request.expectedRevision(),
            owner)));
    }

    private JsonNode invokeConnection(JsonNode input, AuthenticatedContext context) {
        ConnectionInvokeRequest request = read(input, ConnectionInvokeRequest.class);
        String owner = CallerApps.require(context).ownerAppCode();
        IntegrationConnectionAccess.Connection connection =
            requireOwnedConnection(request.connectionId(), owner);
        if (!CONNECTOR_HTTP_REST.equals(connection.connectorId()))
            throw new IllegalArgumentException("Invoke is only supported for connector http.rest");
        SecretMaterialAccess secrets = secrets();
        secrets.assertUsableByOwnerApp(connection.secretRef(), connection.ownerAppCode());
        HttpRestCredential credential = HttpRestCredential.parse(secrets.resolvePlaintext(connection.secretRef()));
        HttpRestInvoker.Result result = httpRestInvoker.invoke(
            credential,
            request.method(),
            request.path(),
            request.query(),
            request.headers(),
            request.body(),
            request.contentType());
        return mapper.valueToTree(new ConnectionInvokeResponse(
            result.statusCode(),
            result.contentType(),
            result.body(),
            result.truncated(),
            result.elapsedMillis()));
    }

    private JsonNode acceptWebhook(JsonNode input, AuthenticatedContext context) {
        WebhookAcceptRequest request = read(input, WebhookAcceptRequest.class);
        if (request.eventId() == null || request.eventId().isBlank())
            throw new IllegalArgumentException("eventId is required");
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.payload() == null || request.payload().isNull() || !request.payload().isObject())
            throw new IllegalArgumentException("payload must be a JSON object");
        if (request.enqueueSync() == null)
            throw new IllegalArgumentException("enqueueSync is required");
        String owner = CallerApps.require(context).ownerAppCode();
        IntegrationConnectionAccess.Connection connection =
            requireOwnedConnection(request.connectionId(), owner);
        String eventId = request.eventId().trim();
        String payloadJson = request.payload().toString();
        SecretMaterialAccess secrets = secrets();
        secrets.assertUsableByOwnerApp(connection.secretRef(), connection.ownerAppCode());
        HttpRestCredential credential = HttpRestCredential.parse(secrets.resolvePlaintext(connection.secretRef()));
        WebhookHmac.verifyOrThrow(credential.webhookHmacSecret(), payloadJson, request.signature());
        WebhookTimestamp.verifyOrThrow(
            credential.webhookHmacSecret(), request.timestampEpochSeconds(), 300);
        // ADR-0164: eventId is APP-local; foreign rows are invisible via findWebhook(eventId, owner).
        var existing = connections().findWebhook(eventId, owner);
        if (existing.isPresent()) {
            IntegrationConnectionAccess.WebhookEvent prior = existing.get();
            return mapper.valueToTree(new WebhookAcceptResponse(
                true, prior.eventId(), prior.connectionId(), prior.status(), false, null, true));
        }
        if (request.enqueueSync()) {
            if (request.resourceType() == null || request.resourceType().isBlank())
                throw new IllegalArgumentException("resourceType is required when enqueueSync is true");
            String resourceType = request.resourceType().trim();
            requireSyncMapping(request.connectionId().trim(), owner, resourceType);
            IntegrationConnectionAccess.WebhookSyncFanOut fanOut = connections()
                .appendAcceptedWebhookWithInboundSync(
                    eventId, request.connectionId().trim(), owner, payloadJson, resourceType);
            return mapper.valueToTree(new WebhookAcceptResponse(
                true, fanOut.webhook().eventId(), fanOut.webhook().connectionId(),
                fanOut.webhook().status(), true, fanOut.syncJob().jobId(), false));
        }
        IntegrationConnectionAccess.WebhookEvent stored = connections().appendAcceptedWebhook(
            eventId, request.connectionId().trim(), owner, payloadJson);
        return mapper.valueToTree(new WebhookAcceptResponse(
            true, stored.eventId(), stored.connectionId(), stored.status(), false, null, false));
    }

    private JsonNode getWebhook(JsonNode input, AuthenticatedContext context) {
        WebhookGetRequest request = read(input, WebhookGetRequest.class);
        String owner = CallerApps.require(context).ownerAppCode();
        return connections().findWebhook(request.eventId(), owner)
            .<JsonNode>map(event -> mapper.valueToTree(WebhookGetResponse.found(event)))
            .orElseGet(() -> mapper.valueToTree(WebhookGetResponse.missing()));
    }

    private JsonNode listAcceptedWebhooks(JsonNode input, AuthenticatedContext context) {
        WebhookListAcceptedRequest request = read(input, WebhookListAcceptedRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.limit() == null || request.limit() < 1 || request.limit() > 200)
            throw new IllegalArgumentException("limit must be between 1 and 200");
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        List<WebhookEventView> items = connections()
            .listAcceptedWebhooks(request.connectionId().trim(), owner, request.limit()).stream()
            .map(WebhookEventView::from)
            .toList();
        return mapper.valueToTree(new WebhookListResponse(items));
    }

    private JsonNode failWebhook(JsonNode input, AuthenticatedContext context) {
        WebhookFailRequest request = read(input, WebhookFailRequest.class);
        if (request.eventId() == null || request.eventId().isBlank())
            throw new IllegalArgumentException("eventId is required");
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String owner = CallerApps.require(context).ownerAppCode();
        IntegrationConnectionAccess.WebhookEvent current = connections()
            .findWebhook(request.eventId().trim(), owner)
            .orElseThrow(() -> new IllegalArgumentException("Webhook event not found"));
        IntegrationConnectionAccess.WebhookEvent failed = connections()
            .markWebhookFailed(current.eventId(), owner, request.expectedRevision());
        return mapper.valueToTree(WebhookEventView.from(failed));
    }

    private JsonNode acceptSync(JsonNode input, AuthenticatedContext context) {
        SyncAcceptRequest request = read(input, SyncAcceptRequest.class);
        if (request.jobId() == null || request.jobId().isBlank())
            throw new IllegalArgumentException("jobId is required");
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.direction() == null || request.direction().isBlank())
            throw new IllegalArgumentException("direction is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        if (request.request() == null || request.request().isNull() || !request.request().isObject())
            throw new IllegalArgumentException("request must be a JSON object");
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        String connectionId = request.connectionId().trim();
        String direction = request.direction().trim();
        String resourceType = request.resourceType().trim();
        requireSyncCatalogForAccept(connectionId, owner, direction, resourceType);
        IntegrationConnectionAccess.SyncJob stored = connections().appendAcceptedSyncJob(
            request.jobId().trim(),
            connectionId,
            owner,
            direction,
            resourceType,
            request.request().toString());
        return mapper.valueToTree(new SyncAcceptResponse(
            true, stored.jobId(), stored.connectionId(), stored.direction(),
            stored.resourceType(), stored.status()));
    }

    private void requireSyncCatalogForAccept(
        String connectionId, String ownerAppCode, String direction, String resourceType
    ) {
        requireSyncMapping(connectionId, ownerAppCode, resourceType);
        if (IntegrationConnectionAccess.SYNC_DIRECTION_OUTBOUND.equals(direction)) {
            connections().findSyncResource(connectionId, ownerAppCode, resourceType)
                .orElseThrow(() -> new IllegalArgumentException("Sync resource template not found"));
        }
    }

    private void requireSyncMapping(String connectionId, String ownerAppCode, String resourceType) {
        connections().findSyncMapping(connectionId, ownerAppCode, resourceType)
            .orElseThrow(() -> new IllegalArgumentException("Sync mapping not found"));
    }

    private JsonNode getSync(JsonNode input, AuthenticatedContext context) {
        SyncGetRequest request = read(input, SyncGetRequest.class);
        if (request.jobId() == null || request.jobId().isBlank())
            throw new IllegalArgumentException("jobId is required");
        String owner = CallerApps.require(context).ownerAppCode();
        return connections().findSyncJob(request.jobId().trim(), owner)
            .<JsonNode>map(job -> mapper.valueToTree(SyncGetResponse.found(job)))
            .orElseGet(() -> mapper.valueToTree(SyncGetResponse.missing()));
    }

    private JsonNode listAcceptedSyncJobs(JsonNode input, AuthenticatedContext context) {
        SyncListAcceptedRequest request = read(input, SyncListAcceptedRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.limit() == null || request.limit() < 1 || request.limit() > 200)
            throw new IllegalArgumentException("limit must be between 1 and 200");
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        List<SyncJobView> items = connections()
            .listAcceptedSyncJobs(request.connectionId().trim(), owner, request.limit()).stream()
            .map(SyncJobView::from)
            .toList();
        return mapper.valueToTree(new SyncListResponse(items));
    }

    private JsonNode failSync(JsonNode input, AuthenticatedContext context) {
        SyncFailRequest request = read(input, SyncFailRequest.class);
        if (request.jobId() == null || request.jobId().isBlank())
            throw new IllegalArgumentException("jobId is required");
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String owner = CallerApps.require(context).ownerAppCode();
        IntegrationConnectionAccess.SyncJob current = connections()
            .findSyncJob(request.jobId().trim(), owner)
            .orElseThrow(() -> new IllegalArgumentException("Sync job not found"));
        IntegrationConnectionAccess.SyncJob failed = connections()
            .markSyncFailed(current.jobId(), owner, request.expectedRevision());
        return mapper.valueToTree(SyncJobView.from(failed));
    }

    private JsonNode createSyncResource(JsonNode input, AuthenticatedContext context) {
        SyncResourceCreateRequest request = read(input, SyncResourceCreateRequest.class);
        requireSyncResourceFields(request.connectionId(), request.resourceType(),
            request.method(), request.path(), request.headers(), request.query());
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        IntegrationConnectionAccess.SyncResourceTemplate stored = connections().createSyncResource(
            request.connectionId().trim(),
            owner,
            request.resourceType().trim(),
            request.method().trim(),
            request.path().trim(),
            request.headers().toString(),
            request.query().toString());
        return mapper.valueToTree(SyncResourceView.from(stored));
    }

    private JsonNode updateSyncResource(JsonNode input, AuthenticatedContext context) {
        SyncResourceUpdateRequest request = read(input, SyncResourceUpdateRequest.class);
        requireSyncResourceFields(request.connectionId(), request.resourceType(),
            request.method(), request.path(), request.headers(), request.query());
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        IntegrationConnectionAccess.SyncResourceTemplate stored = connections().updateSyncResource(
            request.connectionId().trim(),
            owner,
            request.resourceType().trim(),
            request.method().trim(),
            request.path().trim(),
            request.headers().toString(),
            request.query().toString(),
            request.expectedRevision());
        return mapper.valueToTree(SyncResourceView.from(stored));
    }

    private JsonNode executeSync(JsonNode input, AuthenticatedContext context) {
        SyncExecuteRequest request = read(input, SyncExecuteRequest.class);
        if (request.jobId() == null || request.jobId().isBlank())
            throw new IllegalArgumentException("jobId is required");
        String owner = CallerApps.require(context).ownerAppCode();
        IntegrationConnectionAccess.SyncJob job = connections().findSyncJob(request.jobId().trim(), owner)
            .orElseThrow(() -> new IllegalArgumentException("Sync job not found"));
        if (!IntegrationConnectionAccess.SYNC_ACCEPTED.equals(job.status()))
            throw new IllegalArgumentException("Sync job is not ACCEPTED");
        if (!IntegrationConnectionAccess.SYNC_DIRECTION_OUTBOUND.equals(job.direction()))
            throw new IllegalArgumentException("Sync execute requires OUTBOUND direction");
        IntegrationConnectionAccess.Connection connection =
            requireOwnedConnection(job.connectionId(), owner);
        if (!CONNECTOR_HTTP_REST.equals(connection.connectorId()))
            throw new IllegalArgumentException("Sync execute requires connector http.rest");
        IntegrationConnectionAccess.SyncResourceTemplate template = connections()
            .findSyncResource(job.connectionId(), owner, job.resourceType())
            .orElseThrow(() -> new IllegalArgumentException("Sync resource template not found"));
        IntegrationConnectionAccess.SyncMapping mapping = connections()
            .findSyncMapping(job.connectionId(), owner, job.resourceType())
            .orElseThrow(() -> new IllegalArgumentException("Sync mapping not found"));
        JsonNode spec;
        try {
            spec = mapper.readTree(mapping.specJson());
        } catch (Exception exception) {
            throw new IllegalArgumentException("Sync mapping spec must be JSON", exception);
        }
        SyncFieldMapper.validateSpec(spec);
        JsonNode requestRules = spec.get("request");
        JsonNode responseRules = spec.get("response");
        String outboundBody = requestRules.isEmpty()
            ? job.requestJson()
            : SyncFieldMapper.apply(job.requestJson(), requestRules).toString();
        SecretMaterialAccess secrets = secrets();
        secrets.assertUsableByOwnerApp(connection.secretRef(), connection.ownerAppCode());
        HttpRestCredential credential = HttpRestCredential.parse(secrets.resolvePlaintext(connection.secretRef()));
        String path = SyncPathExpander.expand(template.path(), job.requestJson());
        Map<String, String> query = SyncPathExpander.expandQuery(template.queryJson(), job.requestJson());
        Map<String, String> headers = readHeaderMap(template.headersJson());
        boolean noBody = IntegrationConnectionAccess.SYNC_HTTP_GET.equals(template.method())
            || IntegrationConnectionAccess.SYNC_HTTP_DELETE.equals(template.method());
        HttpRestInvoker.Result result = httpRestInvoker.invoke(
            credential,
            template.method(),
            path,
            query,
            headers,
            noBody ? null : outboundBody,
            noBody ? null : "application/json; charset=utf-8");
        ObjectNode responseNode = mapper.createObjectNode()
            .put("body", result.body())
            .put("contentType", result.contentType() == null ? "" : result.contentType())
            .put("truncated", result.truncated())
            .put("elapsedMillis", result.elapsedMillis());
        if (!responseRules.isEmpty()) {
            JsonNode bodyNode;
            try {
                bodyNode = mapper.readTree(result.body() == null || result.body().isBlank() ? "null" : result.body());
            } catch (Exception exception) {
                throw new IllegalArgumentException("response body must be JSON object when response mapping is set",
                    exception);
            }
            if (bodyNode == null || !bodyNode.isObject())
                throw new IllegalArgumentException("response body must be JSON object when response mapping is set");
            responseNode.set("mapped", SyncFieldMapper.apply(bodyNode.toString(), responseRules));
        }
        boolean success = result.statusCode() >= 200 && result.statusCode() < 300;
        if (!success)
            responseNode.put("failureKind", OutboundFailure.fromHttpStatus(result.statusCode()).name());
        String toStatus = success
            ? IntegrationConnectionAccess.SYNC_COMPLETED
            : IntegrationConnectionAccess.SYNC_FAILED;
        IntegrationConnectionAccess.SyncJob finished = connections().finishSyncWithHttp(
            job.jobId(), owner, job.revision(), toStatus, result.statusCode(), responseNode.toString());
        return mapper.valueToTree(SyncExecuteResponse.from(finished));
    }

    private JsonNode createSyncMapping(JsonNode input, AuthenticatedContext context) {
        SyncMappingWriteRequest request = read(input, SyncMappingWriteRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        if (request.spec() == null || request.spec().isNull() || !request.spec().isObject())
            throw new IllegalArgumentException("spec must be a JSON object");
        SyncFieldMapper.validateSpec(request.spec());
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        IntegrationConnectionAccess.SyncMapping stored = connections().createSyncMapping(
            request.connectionId().trim(),
            owner,
            request.resourceType().trim(),
            request.spec().toString());
        return mapper.valueToTree(SyncMappingView.from(stored));
    }

    private JsonNode updateSyncMapping(JsonNode input, AuthenticatedContext context) {
        SyncMappingUpdateRequest request = read(input, SyncMappingUpdateRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        if (request.spec() == null || request.spec().isNull() || !request.spec().isObject())
            throw new IllegalArgumentException("spec must be a JSON object");
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        SyncFieldMapper.validateSpec(request.spec());
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        IntegrationConnectionAccess.SyncMapping stored = connections().updateSyncMapping(
            request.connectionId().trim(),
            owner,
            request.resourceType().trim(),
            request.spec().toString(),
            request.expectedRevision());
        return mapper.valueToTree(SyncMappingView.from(stored));
    }

    private JsonNode deleteSyncMapping(JsonNode input, AuthenticatedContext context) {
        SyncMappingDeleteRequest request = read(input, SyncMappingDeleteRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        connections().deleteSyncMapping(
            request.connectionId().trim(),
            owner,
            request.resourceType().trim(),
            request.expectedRevision());
        return mapper.valueToTree(new SyncMappingDeleteResponse(true));
    }

    private JsonNode getSyncMapping(JsonNode input, AuthenticatedContext context) {
        SyncMappingGetRequest request = read(input, SyncMappingGetRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        String owner = CallerApps.require(context).ownerAppCode();
        if (!ownedConnectionId(request.connectionId().trim(), owner))
            return mapper.valueToTree(SyncMappingGetResponse.missing());
        return connections()
            .findSyncMapping(request.connectionId().trim(), owner, request.resourceType().trim())
            .<JsonNode>map(mapping -> mapper.valueToTree(SyncMappingGetResponse.found(mapping)))
            .orElseGet(() -> mapper.valueToTree(SyncMappingGetResponse.missing()));
    }

    private JsonNode listSyncMappings(JsonNode input, AuthenticatedContext context) {
        SyncMappingListRequest request = read(input, SyncMappingListRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.limit() == null || request.limit() < 1 || request.limit() > 200)
            throw new IllegalArgumentException("limit must be between 1 and 200");
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        List<SyncMappingView> items = connections()
            .listSyncMappings(request.connectionId().trim(), owner, request.limit()).stream()
            .map(SyncMappingView::from)
            .toList();
        return mapper.valueToTree(new SyncMappingListResponse(items));
    }

    private Map<String, String> readHeaderMap(String headersJson) {
        try {
            JsonNode node = mapper.readTree(headersJson == null || headersJson.isBlank() ? "{}" : headersJson);
            if (!node.isObject())
                throw new IllegalArgumentException("headers must be a JSON object");
            Map<String, String> headers = new java.util.LinkedHashMap<>();
            node.fields().forEachRemaining(entry -> {
                if (entry.getValue() == null || entry.getValue().isNull() || !entry.getValue().isValueNode())
                    throw new IllegalArgumentException("headers values must be scalars");
                headers.put(entry.getKey(), entry.getValue().asText());
            });
            return headers;
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalArgumentException("headers must be a JSON object", exception);
        }
    }

    private JsonNode deleteSyncResource(JsonNode input, AuthenticatedContext context) {
        SyncResourceDeleteRequest request = read(input, SyncResourceDeleteRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        connections().deleteSyncResource(
            request.connectionId().trim(),
            owner,
            request.resourceType().trim(),
            request.expectedRevision());
        return mapper.valueToTree(new SyncResourceDeleteResponse(true));
    }

    private JsonNode getSyncResource(JsonNode input, AuthenticatedContext context) {
        SyncResourceGetRequest request = read(input, SyncResourceGetRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        String owner = CallerApps.require(context).ownerAppCode();
        if (!ownedConnectionId(request.connectionId().trim(), owner))
            return mapper.valueToTree(SyncResourceGetResponse.missing());
        return connections()
            .findSyncResource(request.connectionId().trim(), owner, request.resourceType().trim())
            .<JsonNode>map(template -> mapper.valueToTree(SyncResourceGetResponse.found(template)))
            .orElseGet(() -> mapper.valueToTree(SyncResourceGetResponse.missing()));
    }

    private JsonNode listSyncResources(JsonNode input, AuthenticatedContext context) {
        SyncResourceListRequest request = read(input, SyncResourceListRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.limit() == null || request.limit() < 1 || request.limit() > 200)
            throw new IllegalArgumentException("limit must be between 1 and 200");
        String owner = CallerApps.require(context).ownerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        List<SyncResourceView> items = connections()
            .listSyncResources(request.connectionId().trim(), owner, request.limit()).stream()
            .map(SyncResourceView::from)
            .toList();
        return mapper.valueToTree(new SyncResourceListResponse(items));
    }

    private static void requireSyncResourceFields(
        String connectionId, String resourceType, String method, String path,
        JsonNode headers, JsonNode query
    ) {
        if (connectionId == null || connectionId.isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (resourceType == null || resourceType.isBlank())
            throw new IllegalArgumentException("resourceType is required");
        if (method == null || method.isBlank())
            throw new IllegalArgumentException("method is required");
        if (path == null || path.isBlank())
            throw new IllegalArgumentException("path is required");
        if (headers == null || headers.isNull() || !headers.isObject())
            throw new IllegalArgumentException("headers must be a JSON object");
        if (query == null || query.isNull() || !query.isObject())
            throw new IllegalArgumentException("query must be a JSON object");
    }

    private void requireKnownConnector(String connectorId) {
        if (!connectorCatalog().isRegistered(connectorId))
            throw new IllegalArgumentException("Unknown connectorId");
    }

    private IntegrationConnectionAccess.Connection requireOwnedConnection(
        String connectionId, String ownerAppCode
    ) {
        return connections().findActive(connectionId, ownerAppCode)
            .orElseThrow(() -> new IllegalArgumentException("Connection not found"));
    }

    private boolean ownedConnectionId(String connectionId, String ownerAppCode) {
        return connections().findActive(connectionId, ownerAppCode).isPresent();
    }

    private IntegrationConnectorCatalogAccess connectorCatalog() {
        return pluginContext.service(SERVICE_CONNECTOR_CATALOG, IntegrationConnectorCatalogAccess.class);
    }

    private static String blankToObjectJson(String configJson) {
        if (configJson == null || configJson.isBlank())
            return "{}";
        return configJson.trim();
    }

    private IntegrationConnectionAccess connections() {
        return pluginContext.service(SERVICE_CONNECTION_STORE, IntegrationConnectionAccess.class);
    }

    private SecretMaterialAccess secrets() {
        return pluginContext.service(SERVICE_SECRET_MATERIAL, SecretMaterialAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record ConnectorView(String connectorId, String displayName, String contributingPluginId) {
        static ConnectorView from(IntegrationConnectorCatalogAccess.ConnectorType type) {
            return new ConnectorView(type.connectorId(), type.displayName(), type.contributingPluginId());
        }
    }
    private record ConnectorListResponse(List<ConnectorView> items) {}
    private record ConnectorGetRequest(String connectorId) {}
    private record ConnectorGetResponse(
        boolean found, String connectorId, String displayName, String contributingPluginId
    ) {
        static ConnectorGetResponse found(IntegrationConnectorCatalogAccess.ConnectorType type) {
            return new ConnectorGetResponse(true, type.connectorId(), type.displayName(),
                type.contributingPluginId());
        }

        static ConnectorGetResponse missing() {
            return new ConnectorGetResponse(false, null, null, null);
        }
    }

    private record ConnectionView(
        String connectionId,
        String connectorId,
        String displayName,
        String secretRef,
        String ownerAppCode,
        String configJson,
        String status,
        long revision
    ) {
        static ConnectionView from(IntegrationConnectionAccess.Connection connection) {
            return new ConnectionView(
                connection.connectionId(),
                connection.connectorId(),
                connection.displayName(),
                connection.secretRef(),
                connection.ownerAppCode(),
                connection.configJson() == null ? "{}" : connection.configJson(),
                connection.status(),
                connection.revision());
        }
    }

    private record ConnectionListResponse(List<ConnectionView> items) {}
    private record ConnectionGetRequest(String connectionId) {}
    private record ConnectionGetResponse(
        boolean found,
        String connectionId,
        String connectorId,
        String displayName,
        String secretRef,
        String ownerAppCode,
        String configJson,
        String status,
        Long revision
    ) {
        static ConnectionGetResponse found(IntegrationConnectionAccess.Connection connection) {
            return new ConnectionGetResponse(true,
                connection.connectionId(), connection.connectorId(), connection.displayName(),
                connection.secretRef(), connection.ownerAppCode(),
                connection.configJson() == null ? "{}" : connection.configJson(),
                connection.status(), connection.revision());
        }

        static ConnectionGetResponse missing() {
            return new ConnectionGetResponse(false, null, null, null, null, null, null, null, null);
        }
    }

    private record ConnectionCreateRequest(
        String connectionId,
        String connectorId,
        String displayName,
        String secretRef,
        String ownerAppCode,
        String configJson
    ) {}

    private record ConnectionUpdateRequest(
        String connectionId,
        String displayName,
        String secretRef,
        String configJson,
        long expectedRevision
    ) {}

    private record ConnectionDeleteRequest(String connectionId, long expectedRevision) {}

    private record ConnectionInvokeRequest(
        String connectionId,
        String method,
        String path,
        Map<String, String> query,
        Map<String, String> headers,
        String body,
        String contentType
    ) {}

    private record ConnectionInvokeResponse(
        int statusCode,
        String contentType,
        String body,
        boolean truncated,
        long elapsedMillis
    ) {}

    private record WebhookAcceptRequest(
        String eventId,
        String connectionId,
        JsonNode payload,
        String signature,
        Long timestampEpochSeconds,
        Boolean enqueueSync,
        String resourceType
    ) {}

    private record WebhookAcceptResponse(
        boolean accepted,
        String eventId,
        String connectionId,
        String status,
        boolean enqueueSync,
        String syncJobId,
        boolean duplicate
    ) {}

    private record WebhookGetRequest(String eventId) {}

    private record WebhookFailRequest(String eventId, Long expectedRevision) {}

    private record WebhookGetResponse(
        boolean found,
        String eventId,
        String connectionId,
        String payloadJson,
        String status,
        Long revision
    ) {
        static WebhookGetResponse found(IntegrationConnectionAccess.WebhookEvent event) {
            return new WebhookGetResponse(
                true, event.eventId(), event.connectionId(), event.payloadJson(),
                event.status(), event.revision());
        }

        static WebhookGetResponse missing() {
            return new WebhookGetResponse(false, null, null, null, null, null);
        }
    }

    private record WebhookListAcceptedRequest(String connectionId, Integer limit) {}

    private record WebhookEventView(
        String eventId,
        String connectionId,
        String payloadJson,
        String status,
        long revision
    ) {
        static WebhookEventView from(IntegrationConnectionAccess.WebhookEvent event) {
            return new WebhookEventView(
                event.eventId(), event.connectionId(), event.payloadJson(),
                event.status(), event.revision());
        }
    }

    private record WebhookListResponse(List<WebhookEventView> items) {}

    private record SyncAcceptRequest(
        String jobId,
        String connectionId,
        String direction,
        String resourceType,
        JsonNode request
    ) {}

    private record SyncAcceptResponse(
        boolean accepted,
        String jobId,
        String connectionId,
        String direction,
        String resourceType,
        String status
    ) {}

    private record SyncGetRequest(String jobId) {}

    private record SyncFailRequest(String jobId, Long expectedRevision) {}

    private record SyncGetResponse(
        boolean found,
        String jobId,
        String connectionId,
        String direction,
        String resourceType,
        String requestJson,
        String status,
        Integer httpStatus,
        String responseJson,
        Long revision
    ) {
        static SyncGetResponse found(IntegrationConnectionAccess.SyncJob job) {
            return new SyncGetResponse(
                true, job.jobId(), job.connectionId(), job.direction(), job.resourceType(),
                job.requestJson(), job.status(), job.httpStatus(), job.responseJson(), job.revision());
        }

        static SyncGetResponse missing() {
            return new SyncGetResponse(false, null, null, null, null, null, null, null, null, null);
        }
    }

    private record SyncListAcceptedRequest(String connectionId, Integer limit) {}

    private record SyncJobView(
        String jobId,
        String connectionId,
        String direction,
        String resourceType,
        String requestJson,
        String status,
        Integer httpStatus,
        String responseJson,
        long revision
    ) {
        static SyncJobView from(IntegrationConnectionAccess.SyncJob job) {
            return new SyncJobView(
                job.jobId(), job.connectionId(), job.direction(), job.resourceType(),
                job.requestJson(), job.status(), job.httpStatus(), job.responseJson(), job.revision());
        }
    }

    private record SyncListResponse(List<SyncJobView> items) {}

    private record SyncExecuteRequest(String jobId) {}

    private record SyncExecuteResponse(
        String jobId,
        String status,
        Integer httpStatus,
        String responseJson,
        long revision
    ) {
        static SyncExecuteResponse from(IntegrationConnectionAccess.SyncJob job) {
            return new SyncExecuteResponse(
                job.jobId(), job.status(), job.httpStatus(), job.responseJson(), job.revision());
        }
    }

    private record SyncResourceCreateRequest(
        String connectionId,
        String resourceType,
        String method,
        String path,
        JsonNode headers,
        JsonNode query
    ) {}

    private record SyncResourceUpdateRequest(
        String connectionId,
        String resourceType,
        String method,
        String path,
        JsonNode headers,
        JsonNode query,
        Long expectedRevision
    ) {}

    private record SyncResourceDeleteRequest(
        String connectionId,
        String resourceType,
        Long expectedRevision
    ) {}

    private record SyncResourceGetRequest(String connectionId, String resourceType) {}

    private record SyncResourceListRequest(String connectionId, Integer limit) {}

    private record SyncResourceView(
        String connectionId,
        String resourceType,
        String method,
        String path,
        String headersJson,
        String queryJson,
        long revision
    ) {
        static SyncResourceView from(IntegrationConnectionAccess.SyncResourceTemplate template) {
            return new SyncResourceView(
                template.connectionId(), template.resourceType(), template.method(),
                template.path(), template.headersJson(), template.queryJson(), template.revision());
        }
    }

    private record SyncResourceGetResponse(
        boolean found,
        String connectionId,
        String resourceType,
        String method,
        String path,
        String headersJson,
        String queryJson,
        Long revision
    ) {
        static SyncResourceGetResponse found(IntegrationConnectionAccess.SyncResourceTemplate template) {
            return new SyncResourceGetResponse(
                true, template.connectionId(), template.resourceType(), template.method(),
                template.path(), template.headersJson(), template.queryJson(), template.revision());
        }

        static SyncResourceGetResponse missing() {
            return new SyncResourceGetResponse(false, null, null, null, null, null, null, null);
        }
    }

    private record SyncResourceListResponse(List<SyncResourceView> items) {}

    private record SyncResourceDeleteResponse(boolean deleted) {}

    private record SyncMappingWriteRequest(
        String connectionId,
        String resourceType,
        JsonNode spec
    ) {}

    private record SyncMappingUpdateRequest(
        String connectionId,
        String resourceType,
        JsonNode spec,
        Long expectedRevision
    ) {}

    private record SyncMappingDeleteRequest(
        String connectionId,
        String resourceType,
        Long expectedRevision
    ) {}

    private record SyncMappingGetRequest(String connectionId, String resourceType) {}

    private record SyncMappingListRequest(String connectionId, Integer limit) {}

    private record SyncMappingView(
        String connectionId,
        String resourceType,
        String specJson,
        long revision
    ) {
        static SyncMappingView from(IntegrationConnectionAccess.SyncMapping mapping) {
            return new SyncMappingView(
                mapping.connectionId(), mapping.resourceType(), mapping.specJson(), mapping.revision());
        }
    }

    private record SyncMappingGetResponse(
        boolean found,
        String connectionId,
        String resourceType,
        String specJson,
        Long revision
    ) {
        static SyncMappingGetResponse found(IntegrationConnectionAccess.SyncMapping mapping) {
            return new SyncMappingGetResponse(
                true, mapping.connectionId(), mapping.resourceType(), mapping.specJson(), mapping.revision());
        }

        static SyncMappingGetResponse missing() {
            return new SyncMappingGetResponse(false, null, null, null, null);
        }
    }

    private record SyncMappingListResponse(List<SyncMappingView> items) {}

    private record SyncMappingDeleteResponse(boolean deleted) {}
}
