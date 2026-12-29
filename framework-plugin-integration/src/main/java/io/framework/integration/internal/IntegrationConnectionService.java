package io.framework.integration.internal;

import io.framework.api.integration.IntegrationConnectionAccess;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Integration API facade. Catalog, webhook ledger, sync jobs and mapping templates have separate
 * persistence responsibilities within this plugin.
 */
@Service
public class IntegrationConnectionService implements IntegrationConnectionAccess {

    private final IntegrationConnectionStore connections;

    private final IntegrationWebhookService webhooks;

    private final IntegrationSyncJobService jobs;

    private final IntegrationSyncTemplateService templates;

    public IntegrationConnectionService(
            IntegrationConnectionStore connections,
            IntegrationWebhookService webhooks,
            IntegrationSyncJobService jobs,
            IntegrationSyncTemplateService templates) {
        this.connections = connections;
        this.webhooks = webhooks;
        this.jobs = jobs;
        this.templates = templates;
    }

    @Override
    public Connection create(
            String connectionId,
            String connectorId,
            String displayName,
            String secretRef,
            String ownerAppCode,
            String configJson) {
        return connections.create(
                connectionId, connectorId, displayName, secretRef, ownerAppCode, configJson);
    }

    @Override
    public Connection update(
            String connectionId,
            String displayName,
            String secretRef,
            String configJson,
            long expectedRevision,
            String ownerAppCode) {
        return connections.update(
                connectionId, displayName, secretRef, configJson, expectedRevision, ownerAppCode);
    }

    @Override
    public Connection delete(String connectionId, long expectedRevision, String ownerAppCode) {
        return connections.delete(connectionId, expectedRevision, ownerAppCode);
    }

    @Override
    public List<Connection> listActive() {
        return connections.listActive();
    }

    @Override
    public List<Connection> listActive(String ownerAppCode) {
        return connections.listActive(ownerAppCode);
    }

    @Override
    public Optional<Connection> findActive(String connectionId) {
        return connections.findActive(connectionId);
    }

    @Override
    public Optional<Connection> findActive(String connectionId, String ownerAppCode) {
        return connections.findActive(connectionId, ownerAppCode);
    }

    @Override
    public WebhookEvent appendAcceptedWebhook(
            String eventId, String connectionId, String ownerAppCode, String payloadJson) {
        return webhooks.appendAcceptedWebhook(eventId, connectionId, ownerAppCode, payloadJson);
    }

    @Override
    public WebhookSyncFanOut appendAcceptedWebhookWithInboundSync(
            String eventId,
            String connectionId,
            String ownerAppCode,
            String payloadJson,
            String resourceType) {
        return webhooks.appendAcceptedWebhookWithInboundSync(
                eventId, connectionId, ownerAppCode, payloadJson, resourceType);
    }

    @Override
    public Optional<WebhookEvent> findWebhook(String eventId, String ownerAppCode) {
        return webhooks.findWebhook(eventId, ownerAppCode);
    }

    @Override
    public List<WebhookEvent> listAcceptedWebhooks(
            String connectionId, String ownerAppCode, int limit) {
        return webhooks.listAcceptedWebhooks(connectionId, ownerAppCode, limit);
    }

    @Override
    public List<WebhookEvent> listAcceptedWebhooks(int limit) {
        return webhooks.listAcceptedWebhooks(limit);
    }

    @Override
    public WebhookEvent markWebhookCompleted(
            String eventId, String ownerAppCode, long expectedRevision) {
        return webhooks.markWebhookCompleted(eventId, ownerAppCode, expectedRevision);
    }

    @Override
    public WebhookEvent markWebhookFailed(
            String eventId, String ownerAppCode, long expectedRevision) {
        return webhooks.markWebhookFailed(eventId, ownerAppCode, expectedRevision);
    }

    @Override
    public SyncJob appendAcceptedSyncJob(
            String jobId,
            String connectionId,
            String ownerAppCode,
            String direction,
            String resourceType,
            String requestJson) {
        return jobs.appendAcceptedSyncJob(
                jobId, connectionId, ownerAppCode, direction, resourceType, requestJson);
    }

    @Override
    public Optional<SyncJob> findSyncJob(String jobId, String ownerAppCode) {
        return jobs.findSyncJob(jobId, ownerAppCode);
    }

    @Override
    public List<SyncJob> listAcceptedSyncJobs(String connectionId, String ownerAppCode, int limit) {
        return jobs.listAcceptedSyncJobs(connectionId, ownerAppCode, limit);
    }

    @Override
    public List<SyncJob> listAcceptedSyncJobs(int limit) {
        return jobs.listAcceptedSyncJobs(limit);
    }

    @Override
    public SyncJob markSyncCompleted(String jobId, String ownerAppCode, long expectedRevision) {
        return jobs.markSyncCompleted(jobId, ownerAppCode, expectedRevision);
    }

    @Override
    public SyncJob markSyncFailed(String jobId, String ownerAppCode, long expectedRevision) {
        return jobs.markSyncFailed(jobId, ownerAppCode, expectedRevision);
    }

    @Override
    public SyncJob finishSyncWithHttp(
            String jobId,
            String ownerAppCode,
            long expectedRevision,
            String toStatus,
            int httpStatus,
            String responseJson) {
        return jobs.finishSyncWithHttp(
                jobId, ownerAppCode, expectedRevision, toStatus, httpStatus, responseJson);
    }

    @Override
    public SyncJob finishInboundSyncMapped(
            String jobId, String ownerAppCode, long expectedRevision, String responseJson) {
        return jobs.finishInboundSyncMapped(jobId, ownerAppCode, expectedRevision, responseJson);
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
        return templates.createSyncResource(
                connectionId, ownerAppCode, resourceType, method, path, headersJson, queryJson);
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
        return templates.updateSyncResource(
                connectionId,
                ownerAppCode,
                resourceType,
                method,
                path,
                headersJson,
                queryJson,
                expectedRevision);
    }

    @Override
    public void deleteSyncResource(
            String connectionId, String ownerAppCode, String resourceType, long expectedRevision) {
        templates.deleteSyncResource(connectionId, ownerAppCode, resourceType, expectedRevision);
    }

    @Override
    public Optional<SyncResourceTemplate> findSyncResource(
            String connectionId, String ownerAppCode, String resourceType) {
        return templates.findSyncResource(connectionId, ownerAppCode, resourceType);
    }

    @Override
    public List<SyncResourceTemplate> listSyncResources(
            String connectionId, String ownerAppCode, int limit) {
        return templates.listSyncResources(connectionId, ownerAppCode, limit);
    }

    @Override
    public SyncMapping createSyncMapping(
            String connectionId, String ownerAppCode, String resourceType, String specJson) {
        return templates.createSyncMapping(connectionId, ownerAppCode, resourceType, specJson);
    }

    @Override
    public SyncMapping updateSyncMapping(
            String connectionId,
            String ownerAppCode,
            String resourceType,
            String specJson,
            long expectedRevision) {
        return templates.updateSyncMapping(
                connectionId, ownerAppCode, resourceType, specJson, expectedRevision);
    }

    @Override
    public void deleteSyncMapping(
            String connectionId, String ownerAppCode, String resourceType, long expectedRevision) {
        templates.deleteSyncMapping(connectionId, ownerAppCode, resourceType, expectedRevision);
    }

    @Override
    public Optional<SyncMapping> findSyncMapping(
            String connectionId, String ownerAppCode, String resourceType) {
        return templates.findSyncMapping(connectionId, ownerAppCode, resourceType);
    }

    @Override
    public List<SyncMapping> listSyncMappings(String connectionId, String ownerAppCode, int limit) {
        return templates.listSyncMappings(connectionId, ownerAppCode, limit);
    }
}
