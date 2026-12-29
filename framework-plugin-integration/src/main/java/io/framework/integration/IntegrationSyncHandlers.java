package io.framework.integration;

import static io.framework.integration.IntegrationCenterDtos.SyncAcceptRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncAcceptResponse;
import static io.framework.integration.IntegrationCenterDtos.SyncExecuteRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncExecuteResponse;
import static io.framework.integration.IntegrationCenterDtos.SyncFailRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncGetRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncGetResponse;
import static io.framework.integration.IntegrationCenterDtos.SyncJobView;
import static io.framework.integration.IntegrationCenterDtos.SyncListAcceptedRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncListResponse;
import static io.framework.integration.IntegrationCenterDtos.SyncMappingDeleteRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncMappingDeleteResponse;
import static io.framework.integration.IntegrationCenterDtos.SyncMappingGetRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncMappingGetResponse;
import static io.framework.integration.IntegrationCenterDtos.SyncMappingListRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncMappingListResponse;
import static io.framework.integration.IntegrationCenterDtos.SyncMappingUpdateRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncMappingView;
import static io.framework.integration.IntegrationCenterDtos.SyncMappingWriteRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncResourceCreateRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncResourceDeleteRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncResourceDeleteResponse;
import static io.framework.integration.IntegrationCenterDtos.SyncResourceGetRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncResourceGetResponse;
import static io.framework.integration.IntegrationCenterDtos.SyncResourceListRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncResourceListResponse;
import static io.framework.integration.IntegrationCenterDtos.SyncResourceUpdateRequest;
import static io.framework.integration.IntegrationCenterDtos.SyncResourceView;
import static io.framework.integration.IntegrationCenterPluginProvider.CONNECTOR_HTTP_REST;
import static io.framework.integration.IntegrationCenterPluginProvider.SERVICE_CONNECTION_STORE;
import static io.framework.integration.IntegrationCenterPluginProvider.SERVICE_SECRET_MATERIAL;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.app.AppScope;
import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.integration.SyncFieldMapper;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import java.util.List;
import java.util.Map;

/**
 * Owns sync catalog handlers and outbound execution. Uses the current plugin context and trusted
 * AppScope; write-back remains conditional on owner and job revision.
 */
final class IntegrationSyncHandlers {

    IntegrationSyncHandlers(
            ObjectMapper mapper, HttpRestInvoker httpRestInvoker, PluginContext pluginContext) {
        this.mapper = mapper;
        this.httpRestInvoker = httpRestInvoker;
        this.pluginContext = pluginContext;
    }

    private final ObjectMapper mapper;

    private final HttpRestInvoker httpRestInvoker;

    private final PluginContext pluginContext;

    JsonNode acceptSync(JsonNode input, AuthenticatedContext context) {
        SyncAcceptRequest request = read(input, SyncAcceptRequest.class);
        if (request.jobId() == null || request.jobId().isBlank())
            throw new IllegalArgumentException("jobId is required");
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.direction() == null || request.direction().isBlank())
            throw new IllegalArgumentException("direction is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        if (request.request() == null
                || request.request().isNull()
                || !request.request().isObject())
            throw new IllegalArgumentException("request must be a JSON object");
        String owner = AppScope.requireOwnerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        String connectionId = request.connectionId().trim();
        String direction = request.direction().trim();
        String resourceType = request.resourceType().trim();
        requireSyncCatalogForAccept(connectionId, owner, direction, resourceType);
        IntegrationConnectionAccess.SyncJob stored =
                connections()
                        .appendAcceptedSyncJob(
                                request.jobId().trim(),
                                connectionId,
                                owner,
                                direction,
                                resourceType,
                                request.request().toString());
        return mapper.valueToTree(
                new SyncAcceptResponse(
                        true,
                        stored.jobId(),
                        stored.connectionId(),
                        stored.direction(),
                        stored.resourceType(),
                        stored.status()));
    }

    void requireSyncCatalogForAccept(
            String connectionId, String ownerAppCode, String direction, String resourceType) {
        requireSyncMapping(connectionId, ownerAppCode, resourceType);
        if (IntegrationConnectionAccess.SYNC_DIRECTION_OUTBOUND.equals(direction)) {
            connections()
                    .findSyncResource(connectionId, ownerAppCode, resourceType)
                    .orElseThrow(
                            () -> new IllegalArgumentException("Sync resource template not found"));
        }
    }

    void requireSyncMapping(String connectionId, String ownerAppCode, String resourceType) {
        connections()
                .findSyncMapping(connectionId, ownerAppCode, resourceType)
                .orElseThrow(() -> new IllegalArgumentException("Sync mapping not found"));
    }

    JsonNode getSync(JsonNode input, AuthenticatedContext context) {
        SyncGetRequest request = read(input, SyncGetRequest.class);
        if (request.jobId() == null || request.jobId().isBlank())
            throw new IllegalArgumentException("jobId is required");
        String owner = AppScope.requireOwnerAppCode();
        return connections()
                .findSyncJob(request.jobId().trim(), owner)
                .<JsonNode>map(job -> mapper.valueToTree(SyncGetResponse.found(job)))
                .orElseGet(() -> mapper.valueToTree(SyncGetResponse.missing()));
    }

    JsonNode listAcceptedSyncJobs(JsonNode input, AuthenticatedContext context) {
        SyncListAcceptedRequest request = read(input, SyncListAcceptedRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.limit() == null || request.limit() < 1 || request.limit() > 200)
            throw new IllegalArgumentException("limit must be between 1 and 200");
        String owner = AppScope.requireOwnerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        List<SyncJobView> items =
                connections()
                        .listAcceptedSyncJobs(request.connectionId().trim(), owner, request.limit())
                        .stream()
                        .map(SyncJobView::from)
                        .toList();
        return mapper.valueToTree(new SyncListResponse(items));
    }

    JsonNode failSync(JsonNode input, AuthenticatedContext context) {
        SyncFailRequest request = read(input, SyncFailRequest.class);
        if (request.jobId() == null || request.jobId().isBlank())
            throw new IllegalArgumentException("jobId is required");
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String owner = AppScope.requireOwnerAppCode();
        IntegrationConnectionAccess.SyncJob current =
                connections()
                        .findSyncJob(request.jobId().trim(), owner)
                        .orElseThrow(() -> new IllegalArgumentException("Sync job not found"));
        IntegrationConnectionAccess.SyncJob failed =
                connections().markSyncFailed(current.jobId(), owner, request.expectedRevision());
        return mapper.valueToTree(SyncJobView.from(failed));
    }

    JsonNode createSyncResource(JsonNode input, AuthenticatedContext context) {
        SyncResourceCreateRequest request = read(input, SyncResourceCreateRequest.class);
        requireSyncResourceFields(
                request.connectionId(),
                request.resourceType(),
                request.method(),
                request.path(),
                request.headers(),
                request.query());
        String owner = AppScope.requireOwnerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        IntegrationConnectionAccess.SyncResourceTemplate stored =
                connections()
                        .createSyncResource(
                                request.connectionId().trim(),
                                owner,
                                request.resourceType().trim(),
                                request.method().trim(),
                                request.path().trim(),
                                request.headers().toString(),
                                request.query().toString());
        return mapper.valueToTree(SyncResourceView.from(stored));
    }

    JsonNode updateSyncResource(JsonNode input, AuthenticatedContext context) {
        SyncResourceUpdateRequest request = read(input, SyncResourceUpdateRequest.class);
        requireSyncResourceFields(
                request.connectionId(),
                request.resourceType(),
                request.method(),
                request.path(),
                request.headers(),
                request.query());
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String owner = AppScope.requireOwnerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        IntegrationConnectionAccess.SyncResourceTemplate stored =
                connections()
                        .updateSyncResource(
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

    JsonNode executeSync(JsonNode input, AuthenticatedContext context) {
        SyncExecuteRequest request = read(input, SyncExecuteRequest.class);
        if (request.jobId() == null || request.jobId().isBlank())
            throw new IllegalArgumentException("jobId is required");
        String owner = AppScope.requireOwnerAppCode();
        IntegrationConnectionAccess.SyncJob job =
                connections()
                        .findSyncJob(request.jobId().trim(), owner)
                        .orElseThrow(() -> new IllegalArgumentException("Sync job not found"));
        if (!IntegrationConnectionAccess.SYNC_ACCEPTED.equals(job.status()))
            throw new IllegalArgumentException("Sync job is not ACCEPTED");
        if (!IntegrationConnectionAccess.SYNC_DIRECTION_OUTBOUND.equals(job.direction()))
            throw new IllegalArgumentException("Sync execute requires OUTBOUND direction");
        IntegrationConnectionAccess.Connection connection =
                requireOwnedConnection(job.connectionId(), owner);
        if (!CONNECTOR_HTTP_REST.equals(connection.connectorId()))
            throw new IllegalArgumentException("Sync execute requires connector http.rest");
        IntegrationConnectionAccess.SyncResourceTemplate template =
                connections()
                        .findSyncResource(job.connectionId(), owner, job.resourceType())
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "Sync resource template not found"));
        IntegrationConnectionAccess.SyncMapping mapping =
                connections()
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
        String outboundBody =
                requestRules.isEmpty()
                        ? job.requestJson()
                        : SyncFieldMapper.apply(job.requestJson(), requestRules).toString();
        SecretMaterialAccess secrets = secrets();
        HttpRestCredential credential =
                HttpRestCredential.parse(
                        secrets.resolvePlaintextForOwner(
                                connection.secretRef(), connection.ownerAppCode()));
        String path = SyncPathExpander.expand(template.path(), job.requestJson());
        Map<String, String> query =
                SyncPathExpander.expandQuery(template.queryJson(), job.requestJson());
        Map<String, String> headers = readHeaderMap(template.headersJson());
        boolean noBody =
                IntegrationConnectionAccess.SYNC_HTTP_GET.equals(template.method())
                        || IntegrationConnectionAccess.SYNC_HTTP_DELETE.equals(template.method());
        HttpRestInvoker.Result result =
                httpRestInvoker.invoke(
                        credential,
                        template.method(),
                        path,
                        query,
                        headers,
                        noBody ? null : outboundBody,
                        noBody ? null : "application/json; charset=utf-8");
        ObjectNode responseNode = mapSyncResponse(result, responseRules);
        boolean success = result.statusCode() >= 200 && result.statusCode() < 300;
        if (!success)
            responseNode.put(
                    "failureKind", OutboundFailure.fromHttpStatus(result.statusCode()).name());
        String toStatus =
                success
                        ? IntegrationConnectionAccess.SYNC_COMPLETED
                        : IntegrationConnectionAccess.SYNC_FAILED;
        IntegrationConnectionAccess.SyncJob finished =
                connections()
                        .finishSyncWithHttp(
                                job.jobId(),
                                owner,
                                job.revision(),
                                toStatus,
                                result.statusCode(),
                                responseNode.toString());
        return mapper.valueToTree(SyncExecuteResponse.from(finished));
    }

    JsonNode createSyncMapping(JsonNode input, AuthenticatedContext context) {
        SyncMappingWriteRequest request = read(input, SyncMappingWriteRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        if (request.spec() == null || request.spec().isNull() || !request.spec().isObject())
            throw new IllegalArgumentException("spec must be a JSON object");
        SyncFieldMapper.validateSpec(request.spec());
        String owner = AppScope.requireOwnerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        IntegrationConnectionAccess.SyncMapping stored =
                connections()
                        .createSyncMapping(
                                request.connectionId().trim(),
                                owner,
                                request.resourceType().trim(),
                                request.spec().toString());
        return mapper.valueToTree(SyncMappingView.from(stored));
    }

    JsonNode updateSyncMapping(JsonNode input, AuthenticatedContext context) {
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
        String owner = AppScope.requireOwnerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        IntegrationConnectionAccess.SyncMapping stored =
                connections()
                        .updateSyncMapping(
                                request.connectionId().trim(),
                                owner,
                                request.resourceType().trim(),
                                request.spec().toString(),
                                request.expectedRevision());
        return mapper.valueToTree(SyncMappingView.from(stored));
    }

    JsonNode deleteSyncMapping(JsonNode input, AuthenticatedContext context) {
        SyncMappingDeleteRequest request = read(input, SyncMappingDeleteRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String owner = AppScope.requireOwnerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        connections()
                .deleteSyncMapping(
                        request.connectionId().trim(),
                        owner,
                        request.resourceType().trim(),
                        request.expectedRevision());
        return mapper.valueToTree(new SyncMappingDeleteResponse(true));
    }

    JsonNode getSyncMapping(JsonNode input, AuthenticatedContext context) {
        SyncMappingGetRequest request = read(input, SyncMappingGetRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        String owner = AppScope.requireOwnerAppCode();
        if (!ownedConnectionId(request.connectionId().trim(), owner))
            return mapper.valueToTree(SyncMappingGetResponse.missing());
        return connections()
                .findSyncMapping(
                        request.connectionId().trim(), owner, request.resourceType().trim())
                .<JsonNode>map(mapping -> mapper.valueToTree(SyncMappingGetResponse.found(mapping)))
                .orElseGet(() -> mapper.valueToTree(SyncMappingGetResponse.missing()));
    }

    JsonNode listSyncMappings(JsonNode input, AuthenticatedContext context) {
        SyncMappingListRequest request = read(input, SyncMappingListRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.limit() == null || request.limit() < 1 || request.limit() > 200)
            throw new IllegalArgumentException("limit must be between 1 and 200");
        String owner = AppScope.requireOwnerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        List<SyncMappingView> items =
                connections()
                        .listSyncMappings(request.connectionId().trim(), owner, request.limit())
                        .stream()
                        .map(SyncMappingView::from)
                        .toList();
        return mapper.valueToTree(new SyncMappingListResponse(items));
    }

    Map<String, String> readHeaderMap(String headersJson) {
        try {
            JsonNode node =
                    mapper.readTree(
                            headersJson == null || headersJson.isBlank() ? "{}" : headersJson);
            if (!node.isObject())
                throw new IllegalArgumentException("headers must be a JSON object");
            Map<String, String> headers = new java.util.LinkedHashMap<>();
            node.fields()
                    .forEachRemaining(
                            entry -> {
                                if (entry.getValue() == null
                                        || entry.getValue().isNull()
                                        || !entry.getValue().isValueNode())
                                    throw new IllegalArgumentException(
                                            "headers values must be scalars");
                                headers.put(entry.getKey(), entry.getValue().asText());
                            });
            return headers;
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalArgumentException("headers must be a JSON object", exception);
        }
    }

    JsonNode deleteSyncResource(JsonNode input, AuthenticatedContext context) {
        SyncResourceDeleteRequest request = read(input, SyncResourceDeleteRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String owner = AppScope.requireOwnerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        connections()
                .deleteSyncResource(
                        request.connectionId().trim(),
                        owner,
                        request.resourceType().trim(),
                        request.expectedRevision());
        return mapper.valueToTree(new SyncResourceDeleteResponse(true));
    }

    JsonNode getSyncResource(JsonNode input, AuthenticatedContext context) {
        SyncResourceGetRequest request = read(input, SyncResourceGetRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.resourceType() == null || request.resourceType().isBlank())
            throw new IllegalArgumentException("resourceType is required");
        String owner = AppScope.requireOwnerAppCode();
        if (!ownedConnectionId(request.connectionId().trim(), owner))
            return mapper.valueToTree(SyncResourceGetResponse.missing());
        return connections()
                .findSyncResource(
                        request.connectionId().trim(), owner, request.resourceType().trim())
                .<JsonNode>map(
                        template -> mapper.valueToTree(SyncResourceGetResponse.found(template)))
                .orElseGet(() -> mapper.valueToTree(SyncResourceGetResponse.missing()));
    }

    JsonNode listSyncResources(JsonNode input, AuthenticatedContext context) {
        SyncResourceListRequest request = read(input, SyncResourceListRequest.class);
        if (request.connectionId() == null || request.connectionId().isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (request.limit() == null || request.limit() < 1 || request.limit() > 200)
            throw new IllegalArgumentException("limit must be between 1 and 200");
        String owner = AppScope.requireOwnerAppCode();
        requireOwnedConnection(request.connectionId(), owner);
        List<SyncResourceView> items =
                connections()
                        .listSyncResources(request.connectionId().trim(), owner, request.limit())
                        .stream()
                        .map(SyncResourceView::from)
                        .toList();
        return mapper.valueToTree(new SyncResourceListResponse(items));
    }

    static void requireSyncResourceFields(
            String connectionId,
            String resourceType,
            String method,
            String path,
            JsonNode headers,
            JsonNode query) {
        if (connectionId == null || connectionId.isBlank())
            throw new IllegalArgumentException("connectionId is required");
        if (resourceType == null || resourceType.isBlank())
            throw new IllegalArgumentException("resourceType is required");
        if (method == null || method.isBlank())
            throw new IllegalArgumentException("method is required");
        if (path == null || path.isBlank()) throw new IllegalArgumentException("path is required");
        if (headers == null || headers.isNull() || !headers.isObject())
            throw new IllegalArgumentException("headers must be a JSON object");
        if (query == null || query.isNull() || !query.isObject())
            throw new IllegalArgumentException("query must be a JSON object");
    }

    IntegrationConnectionAccess.Connection requireOwnedConnection(
            String connectionId, String ownerAppCode) {
        return connections()
                .findActive(connectionId, ownerAppCode)
                .orElseThrow(() -> new IllegalArgumentException("Connection not found"));
    }

    boolean ownedConnectionId(String connectionId, String ownerAppCode) {
        return connections().findActive(connectionId, ownerAppCode).isPresent();
    }

    IntegrationConnectionAccess connections() {
        return pluginContext.service(SERVICE_CONNECTION_STORE, IntegrationConnectionAccess.class);
    }

    SecretMaterialAccess secrets() {
        return pluginContext.service(SERVICE_SECRET_MATERIAL, SecretMaterialAccess.class);
    }

    <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private ObjectNode mapSyncResponse(HttpRestInvoker.Result result, JsonNode responseRules) {
        ObjectNode responseNode =
                mapper.createObjectNode()
                        .put("body", result.body())
                        .put(
                                "contentType",
                                result.contentType() == null ? "" : result.contentType())
                        .put("truncated", result.truncated())
                        .put("elapsedMillis", result.elapsedMillis());
        if (!responseRules.isEmpty()) {
            JsonNode bodyNode;
            try {
                bodyNode =
                        mapper.readTree(
                                result.body() == null || result.body().isBlank()
                                        ? "null"
                                        : result.body());
            } catch (Exception exception) {
                throw new IllegalArgumentException(
                        "response body must be JSON object when response mapping is set",
                        exception);
            }
            if (bodyNode == null || !bodyNode.isObject())
                throw new IllegalArgumentException(
                        "response body must be JSON object when response mapping is set");
            responseNode.set("mapped", SyncFieldMapper.apply(bodyNode.toString(), responseRules));
        }
        return responseNode;
    }
}
