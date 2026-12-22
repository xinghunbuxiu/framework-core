package io.framework.core.plugin;

import io.framework.api.ai.AiModelAccess;
import io.framework.api.device.DeviceAccess;
import io.framework.api.event.EventOutboxAccess;
import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.messaging.MessagingChannelAccess;
import io.framework.api.organization.OrganizationDirectoryAccess;
import io.framework.api.payment.PaymentAccountAccess;
import io.framework.api.reporting.ReportingReportAccess;
import io.framework.api.scheduler.SchedulerJobAccess;
import io.framework.api.search.SearchIndexAccess;
import io.framework.api.storage.StorageObjectAccess;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import io.framework.core.ai.AiModelAccessConfiguration;
import io.framework.core.ai.AiModelService;
import io.framework.core.device.DeviceAccessConfiguration;
import io.framework.core.device.DeviceRegistryService;
import io.framework.core.event.EventOutboxAccessConfiguration;
import io.framework.core.event.EventOutboxService;
import io.framework.core.integration.FirstPartyConnectorContributionLifecycle;
import io.framework.core.integration.IntegrationConnectionAccessConfiguration;
import io.framework.core.integration.IntegrationConnectionService;
import io.framework.core.integration.IntegrationConnectorCatalogService;
import io.framework.core.messaging.MessagingChannelAccessConfiguration;
import io.framework.core.messaging.MessagingChannelService;
import io.framework.core.organization.OrganizationDirectoryAccessConfiguration;
import io.framework.core.organization.OrganizationDirectoryService;
import io.framework.core.payment.PaymentAccountAccessConfiguration;
import io.framework.core.payment.PaymentAccountService;
import io.framework.core.reporting.ReportingReportAccessConfiguration;
import io.framework.core.reporting.ReportingReportService;
import io.framework.core.scheduler.SchedulerJobAccessConfiguration;
import io.framework.core.scheduler.SchedulerJobService;
import io.framework.core.search.SearchIndexAccessConfiguration;
import io.framework.core.search.SearchIndexService;
import io.framework.core.storage.StorageObjectAccessConfiguration;
import io.framework.core.storage.StorageObjectService;
import io.framework.core.workflow.WorkflowDefinitionAccessConfiguration;
import io.framework.core.workflow.WorkflowDefinitionService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ExclusiveHostStoreSpiLifecycleTest {

    private ExclusiveHostStoreSpiLifecycle newLifecycle(PluginServiceRegistry registry) {
        return new ExclusiveHostStoreSpiLifecycle(
            registry,
            new FirstPartyConnectorContributionLifecycle(new IntegrationConnectorCatalogService()),
            mock(OrganizationDirectoryService.class),
            mock(PaymentAccountService.class),
            mock(IntegrationConnectionService.class),
            mock(EventOutboxService.class),
            mock(SchedulerJobService.class),
            mock(StorageObjectService.class),
            mock(MessagingChannelService.class),
            mock(WorkflowDefinitionService.class),
            mock(SearchIndexService.class),
            mock(ReportingReportService.class),
            mock(AiModelService.class),
            mock(DeviceRegistryService.class));
    }

    @Test
    void registersAndUnregistersOnlyOwnedExclusiveServices() {
        PluginServiceRegistry registry = new PluginServiceRegistry();
        ExclusiveHostStoreSpiLifecycle lifecycle = newLifecycle(registry);

        assertThat(registry.isRegistered(
            OrganizationDirectoryAccessConfiguration.SERVICE_ID,
            OrganizationDirectoryAccessConfiguration.CONTRACT_VERSION)).isFalse();

        lifecycle.registerForOwner("io.framework.organization");
        assertThat(registry.resolve(
            OrganizationDirectoryAccessConfiguration.SERVICE_ID,
            OrganizationDirectoryAccessConfiguration.CONTRACT_VERSION,
            OrganizationDirectoryAccess.class)).isPresent();

        lifecycle.registerForOwner("io.framework.payment");
        assertThat(registry.resolve(
            PaymentAccountAccessConfiguration.SERVICE_ID,
            PaymentAccountAccessConfiguration.CONTRACT_VERSION,
            PaymentAccountAccess.class)).isPresent();

        lifecycle.registerForOwner("io.framework.integration");
        assertThat(registry.resolve(
            IntegrationConnectionAccessConfiguration.SERVICE_ID,
            IntegrationConnectionAccessConfiguration.CONTRACT_VERSION,
            IntegrationConnectionAccess.class)).isPresent();

        lifecycle.registerForOwner("io.framework.event");
        assertThat(registry.resolve(
            EventOutboxAccessConfiguration.SERVICE_ID,
            EventOutboxAccessConfiguration.CONTRACT_VERSION,
            EventOutboxAccess.class)).isPresent();

        lifecycle.registerForOwner("io.framework.scheduler");
        assertThat(registry.resolve(
            SchedulerJobAccessConfiguration.SERVICE_ID,
            SchedulerJobAccessConfiguration.CONTRACT_VERSION,
            SchedulerJobAccess.class)).isPresent();

        lifecycle.registerForOwner("io.framework.storage");
        assertThat(registry.resolve(
            StorageObjectAccessConfiguration.SERVICE_ID,
            StorageObjectAccessConfiguration.CONTRACT_VERSION,
            StorageObjectAccess.class)).isPresent();

        lifecycle.registerForOwner("io.framework.messaging");
        assertThat(registry.resolve(
            MessagingChannelAccessConfiguration.SERVICE_ID,
            MessagingChannelAccessConfiguration.CONTRACT_VERSION,
            MessagingChannelAccess.class)).isPresent();

        lifecycle.registerForOwner("io.framework.workflow");
        assertThat(registry.resolve(
            WorkflowDefinitionAccessConfiguration.SERVICE_ID,
            WorkflowDefinitionAccessConfiguration.CONTRACT_VERSION,
            WorkflowDefinitionAccess.class)).isPresent();

        lifecycle.registerForOwner("io.framework.search");
        assertThat(registry.resolve(
            SearchIndexAccessConfiguration.SERVICE_ID,
            SearchIndexAccessConfiguration.CONTRACT_VERSION,
            SearchIndexAccess.class)).isPresent();

        lifecycle.registerForOwner("io.framework.reporting");
        assertThat(registry.resolve(
            ReportingReportAccessConfiguration.SERVICE_ID,
            ReportingReportAccessConfiguration.CONTRACT_VERSION,
            ReportingReportAccess.class)).isPresent();

        lifecycle.registerForOwner("io.framework.ai");
        assertThat(registry.resolve(
            AiModelAccessConfiguration.SERVICE_ID,
            AiModelAccessConfiguration.CONTRACT_VERSION,
            AiModelAccess.class)).isPresent();

        lifecycle.registerForOwner("io.framework.device");
        assertThat(registry.resolve(
            DeviceAccessConfiguration.SERVICE_ID,
            DeviceAccessConfiguration.CONTRACT_VERSION,
            DeviceAccess.class)).isPresent();

        lifecycle.registerForOwner("org.example.other");
        assertThat(lifecycle.isRegisteredForOwner("org.example.other")).isFalse();

        lifecycle.unregisterForOwner("io.framework.payment");
        assertThat(registry.isRegistered(
            PaymentAccountAccessConfiguration.SERVICE_ID,
            PaymentAccountAccessConfiguration.CONTRACT_VERSION)).isFalse();
        assertThat(registry.isRegistered(
            OrganizationDirectoryAccessConfiguration.SERVICE_ID,
            OrganizationDirectoryAccessConfiguration.CONTRACT_VERSION)).isTrue();

        lifecycle.unregisterAll();
        assertThat(registry.isRegistered(
            OrganizationDirectoryAccessConfiguration.SERVICE_ID,
            OrganizationDirectoryAccessConfiguration.CONTRACT_VERSION)).isFalse();
        assertThat(registry.isRegistered(
            EventOutboxAccessConfiguration.SERVICE_ID,
            EventOutboxAccessConfiguration.CONTRACT_VERSION)).isFalse();
        assertThat(registry.isRegistered(
            SchedulerJobAccessConfiguration.SERVICE_ID,
            SchedulerJobAccessConfiguration.CONTRACT_VERSION)).isFalse();
        assertThat(registry.isRegistered(
            MessagingChannelAccessConfiguration.SERVICE_ID,
            MessagingChannelAccessConfiguration.CONTRACT_VERSION)).isFalse();
        assertThat(registry.isRegistered(
            AiModelAccessConfiguration.SERVICE_ID,
            AiModelAccessConfiguration.CONTRACT_VERSION)).isFalse();
    }

    @Test
    void registerIsIdempotentForSameOwner() {
        PluginServiceRegistry registry = new PluginServiceRegistry();
        ExclusiveHostStoreSpiLifecycle lifecycle = newLifecycle(registry);
        lifecycle.registerForOwner("io.framework.organization");
        lifecycle.registerForOwner("io.framework.organization");
        assertThat(lifecycle.isRegisteredForOwner("io.framework.organization")).isTrue();
    }

    @Test
    void registersFirstPartyConnectorsWhenIntegrationAndStorageBecomeActive() {
        PluginServiceRegistry registry = new PluginServiceRegistry();
        IntegrationConnectorCatalogService catalog = new IntegrationConnectorCatalogService();
        ExclusiveHostStoreSpiLifecycle lifecycle = new ExclusiveHostStoreSpiLifecycle(
            registry,
            new FirstPartyConnectorContributionLifecycle(catalog),
            mock(OrganizationDirectoryService.class),
            mock(PaymentAccountService.class),
            mock(IntegrationConnectionService.class),
            mock(EventOutboxService.class),
            mock(SchedulerJobService.class),
            mock(StorageObjectService.class),
            mock(MessagingChannelService.class),
            mock(WorkflowDefinitionService.class),
            mock(SearchIndexService.class),
            mock(ReportingReportService.class),
            mock(AiModelService.class),
            mock(DeviceRegistryService.class));

        lifecycle.registerForOwner("io.framework.integration");
        lifecycle.registerForOwner("io.framework.storage");
        assertThat(catalog.isRegistered(FirstPartyConnectorContributionLifecycle.CONNECTOR_HTTP_REST)).isTrue();
        assertThat(catalog.isRegistered(FirstPartyConnectorContributionLifecycle.CONNECTOR_S3_COMPATIBLE)).isTrue();

        lifecycle.unregisterForOwner("io.framework.storage");
        assertThat(catalog.isRegistered(FirstPartyConnectorContributionLifecycle.CONNECTOR_S3_COMPATIBLE)).isFalse();
        assertThat(catalog.isRegistered(FirstPartyConnectorContributionLifecycle.CONNECTOR_HTTP_REST)).isTrue();
    }
}
