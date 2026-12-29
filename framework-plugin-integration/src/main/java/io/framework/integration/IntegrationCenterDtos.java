package io.framework.integration;

import com.fasterxml.jackson.databind.JsonNode;
import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.integration.IntegrationConnectorCatalogAccess;
import java.util.List;
import java.util.Map;

/** Integration Center Gate 的传输对象，与 handler 编排逻辑分离。 */
final class IntegrationCenterDtos {
    private IntegrationCenterDtos() {}

    record ConnectorView(String connectorId, String displayName, String contributingPluginId) {
        static ConnectorView from(IntegrationConnectorCatalogAccess.ConnectorType type) {
            return new ConnectorView(
                    type.connectorId(), type.displayName(), type.contributingPluginId());
        }
    }

    record ConnectorListResponse(List<ConnectorView> items) {}

    record ConnectorGetRequest(String connectorId) {}

    record ConnectorGetResponse(
            boolean found, String connectorId, String displayName, String contributingPluginId) {
        static ConnectorGetResponse found(IntegrationConnectorCatalogAccess.ConnectorType type) {
            return new ConnectorGetResponse(
                    true, type.connectorId(), type.displayName(), type.contributingPluginId());
        }

        static ConnectorGetResponse missing() {
            return new ConnectorGetResponse(false, null, null, null);
        }
    }

    record ConnectionView(
            String connectionId,
            String connectorId,
            String displayName,
            String secretRef,
            String ownerAppCode,
            String configJson,
            String status,
            long revision) {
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

    record ConnectionListResponse(List<ConnectionView> items) {}

    record ConnectionGetRequest(String connectionId) {}

    record ConnectionGetResponse(
            boolean found,
            String connectionId,
            String connectorId,
            String displayName,
            String secretRef,
            String ownerAppCode,
            String configJson,
            String status,
            Long revision) {
        static ConnectionGetResponse found(IntegrationConnectionAccess.Connection connection) {
            return new ConnectionGetResponse(
                    true,
                    connection.connectionId(),
                    connection.connectorId(),
                    connection.displayName(),
                    connection.secretRef(),
                    connection.ownerAppCode(),
                    connection.configJson() == null ? "{}" : connection.configJson(),
                    connection.status(),
                    connection.revision());
        }

        static ConnectionGetResponse missing() {
            return new ConnectionGetResponse(false, null, null, null, null, null, null, null, null);
        }
    }

    record ConnectionCreateRequest(
            String connectionId,
            String connectorId,
            String displayName,
            String secretRef,
            String ownerAppCode,
            String configJson) {}

    record ConnectionUpdateRequest(
            String connectionId,
            String displayName,
            String secretRef,
            String configJson,
            long expectedRevision) {}

    record ConnectionDeleteRequest(String connectionId, long expectedRevision) {}

    record ConnectionInvokeRequest(
            String connectionId,
            String method,
            String path,
            Map<String, String> query,
            Map<String, String> headers,
            String body,
            String contentType) {}

    record ConnectionInvokeResponse(
            int statusCode,
            String contentType,
            String body,
            boolean truncated,
            long elapsedMillis) {}

    record WebhookAcceptRequest(
            String eventId,
            String connectionId,
            JsonNode payload,
            String signature,
            Long timestampEpochSeconds,
            Boolean enqueueSync,
            String resourceType) {}

    record WebhookAcceptResponse(
            boolean accepted,
            String eventId,
            String connectionId,
            String status,
            boolean enqueueSync,
            String syncJobId,
            boolean duplicate) {}

    record WebhookGetRequest(String eventId) {}

    record WebhookFailRequest(String eventId, Long expectedRevision) {}

    record WebhookGetResponse(
            boolean found,
            String eventId,
            String connectionId,
            String payloadJson,
            String status,
            Long revision) {
        static WebhookGetResponse found(IntegrationConnectionAccess.WebhookEvent event) {
            return new WebhookGetResponse(
                    true,
                    event.eventId(),
                    event.connectionId(),
                    event.payloadJson(),
                    event.status(),
                    event.revision());
        }

        static WebhookGetResponse missing() {
            return new WebhookGetResponse(false, null, null, null, null, null);
        }
    }

    record WebhookListAcceptedRequest(String connectionId, Integer limit) {}

    record WebhookEventView(
            String eventId, String connectionId, String payloadJson, String status, long revision) {
        static WebhookEventView from(IntegrationConnectionAccess.WebhookEvent event) {
            return new WebhookEventView(
                    event.eventId(),
                    event.connectionId(),
                    event.payloadJson(),
                    event.status(),
                    event.revision());
        }
    }

    record WebhookListResponse(List<WebhookEventView> items) {}

    record SyncAcceptRequest(
            String jobId,
            String connectionId,
            String direction,
            String resourceType,
            JsonNode request) {}

    record SyncAcceptResponse(
            boolean accepted,
            String jobId,
            String connectionId,
            String direction,
            String resourceType,
            String status) {}

    record SyncGetRequest(String jobId) {}

    record SyncFailRequest(String jobId, Long expectedRevision) {}

    record SyncGetResponse(
            boolean found,
            String jobId,
            String connectionId,
            String direction,
            String resourceType,
            String requestJson,
            String status,
            Integer httpStatus,
            String responseJson,
            Long revision) {
        static SyncGetResponse found(IntegrationConnectionAccess.SyncJob job) {
            return new SyncGetResponse(
                    true,
                    job.jobId(),
                    job.connectionId(),
                    job.direction(),
                    job.resourceType(),
                    job.requestJson(),
                    job.status(),
                    job.httpStatus(),
                    job.responseJson(),
                    job.revision());
        }

        static SyncGetResponse missing() {
            return new SyncGetResponse(false, null, null, null, null, null, null, null, null, null);
        }
    }

    record SyncListAcceptedRequest(String connectionId, Integer limit) {}

    record SyncJobView(
            String jobId,
            String connectionId,
            String direction,
            String resourceType,
            String requestJson,
            String status,
            Integer httpStatus,
            String responseJson,
            long revision) {
        static SyncJobView from(IntegrationConnectionAccess.SyncJob job) {
            return new SyncJobView(
                    job.jobId(),
                    job.connectionId(),
                    job.direction(),
                    job.resourceType(),
                    job.requestJson(),
                    job.status(),
                    job.httpStatus(),
                    job.responseJson(),
                    job.revision());
        }
    }

    record SyncListResponse(List<SyncJobView> items) {}

    record SyncExecuteRequest(String jobId) {}

    record SyncExecuteResponse(
            String jobId, String status, Integer httpStatus, String responseJson, long revision) {
        static SyncExecuteResponse from(IntegrationConnectionAccess.SyncJob job) {
            return new SyncExecuteResponse(
                    job.jobId(),
                    job.status(),
                    job.httpStatus(),
                    job.responseJson(),
                    job.revision());
        }
    }

    record SyncResourceCreateRequest(
            String connectionId,
            String resourceType,
            String method,
            String path,
            JsonNode headers,
            JsonNode query) {}

    record SyncResourceUpdateRequest(
            String connectionId,
            String resourceType,
            String method,
            String path,
            JsonNode headers,
            JsonNode query,
            Long expectedRevision) {}

    record SyncResourceDeleteRequest(
            String connectionId, String resourceType, Long expectedRevision) {}

    record SyncResourceGetRequest(String connectionId, String resourceType) {}

    record SyncResourceListRequest(String connectionId, Integer limit) {}

    record SyncResourceView(
            String connectionId,
            String resourceType,
            String method,
            String path,
            String headersJson,
            String queryJson,
            long revision) {
        static SyncResourceView from(IntegrationConnectionAccess.SyncResourceTemplate template) {
            return new SyncResourceView(
                    template.connectionId(),
                    template.resourceType(),
                    template.method(),
                    template.path(),
                    template.headersJson(),
                    template.queryJson(),
                    template.revision());
        }
    }

    record SyncResourceGetResponse(
            boolean found,
            String connectionId,
            String resourceType,
            String method,
            String path,
            String headersJson,
            String queryJson,
            Long revision) {
        static SyncResourceGetResponse found(
                IntegrationConnectionAccess.SyncResourceTemplate template) {
            return new SyncResourceGetResponse(
                    true,
                    template.connectionId(),
                    template.resourceType(),
                    template.method(),
                    template.path(),
                    template.headersJson(),
                    template.queryJson(),
                    template.revision());
        }

        static SyncResourceGetResponse missing() {
            return new SyncResourceGetResponse(false, null, null, null, null, null, null, null);
        }
    }

    record SyncResourceListResponse(List<SyncResourceView> items) {}

    record SyncResourceDeleteResponse(boolean deleted) {}

    record SyncMappingWriteRequest(String connectionId, String resourceType, JsonNode spec) {}

    record SyncMappingUpdateRequest(
            String connectionId, String resourceType, JsonNode spec, Long expectedRevision) {}

    record SyncMappingDeleteRequest(
            String connectionId, String resourceType, Long expectedRevision) {}

    record SyncMappingGetRequest(String connectionId, String resourceType) {}

    record SyncMappingListRequest(String connectionId, Integer limit) {}

    record SyncMappingView(
            String connectionId, String resourceType, String specJson, long revision) {
        static SyncMappingView from(IntegrationConnectionAccess.SyncMapping mapping) {
            return new SyncMappingView(
                    mapping.connectionId(),
                    mapping.resourceType(),
                    mapping.specJson(),
                    mapping.revision());
        }
    }

    record SyncMappingGetResponse(
            boolean found,
            String connectionId,
            String resourceType,
            String specJson,
            Long revision) {
        static SyncMappingGetResponse found(IntegrationConnectionAccess.SyncMapping mapping) {
            return new SyncMappingGetResponse(
                    true,
                    mapping.connectionId(),
                    mapping.resourceType(),
                    mapping.specJson(),
                    mapping.revision());
        }

        static SyncMappingGetResponse missing() {
            return new SyncMappingGetResponse(false, null, null, null, null);
        }
    }

    record SyncMappingListResponse(List<SyncMappingView> items) {}

    record SyncMappingDeleteResponse(boolean deleted) {}
}
