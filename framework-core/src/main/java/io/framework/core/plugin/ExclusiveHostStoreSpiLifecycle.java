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
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 业务 Host store SPI 仅在归属插件进程内 ACTIVE 时注册。
 * 内核共享 SPI（如 secret.material / connector-catalog）仍由各自 Configuration 在启动时注册；
 * 一等 Connector 类型贡献随归属插件 ACTIVE 由 {@link FirstPartyConnectorContributionLifecycle} 登记。
 */
@Component
public class ExclusiveHostStoreSpiLifecycle {
    private final PluginServiceRegistry registry;
    private final FirstPartyConnectorContributionLifecycle firstPartyConnectors;
    private final Map<String, Binding<?>> byPluginId;

    public ExclusiveHostStoreSpiLifecycle(PluginServiceRegistry registry,
                                          FirstPartyConnectorContributionLifecycle firstPartyConnectors,
                                          OrganizationDirectoryService organization,
                                          PaymentAccountService payment,
                                          IntegrationConnectionService integration,
                                          EventOutboxService eventOutbox,
                                          SchedulerJobService schedulerJobs,
                                          StorageObjectService storage,
                                          MessagingChannelService messaging,
                                          WorkflowDefinitionService workflow,
                                          SearchIndexService search,
                                          ReportingReportService reporting,
                                          AiModelService ai,
                                          DeviceRegistryService device) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.firstPartyConnectors = Objects.requireNonNull(firstPartyConnectors, "firstPartyConnectors");
        Map<String, Binding<?>> bindings = new LinkedHashMap<>();
        bindings.put("io.framework.organization", new Binding<>(
            OrganizationDirectoryAccessConfiguration.SERVICE_ID,
            OrganizationDirectoryAccessConfiguration.CONTRACT_VERSION,
            OrganizationDirectoryAccess.class,
            organization));
        bindings.put("io.framework.payment", new Binding<>(
            PaymentAccountAccessConfiguration.SERVICE_ID,
            PaymentAccountAccessConfiguration.CONTRACT_VERSION,
            PaymentAccountAccess.class,
            payment));
        bindings.put("io.framework.integration", new Binding<>(
            IntegrationConnectionAccessConfiguration.SERVICE_ID,
            IntegrationConnectionAccessConfiguration.CONTRACT_VERSION,
            IntegrationConnectionAccess.class,
            integration));
        bindings.put("io.framework.event", new Binding<>(
            EventOutboxAccessConfiguration.SERVICE_ID,
            EventOutboxAccessConfiguration.CONTRACT_VERSION,
            EventOutboxAccess.class,
            eventOutbox));
        bindings.put("io.framework.scheduler", new Binding<>(
            SchedulerJobAccessConfiguration.SERVICE_ID,
            SchedulerJobAccessConfiguration.CONTRACT_VERSION,
            SchedulerJobAccess.class,
            schedulerJobs));
        bindings.put("io.framework.storage", new Binding<>(
            StorageObjectAccessConfiguration.SERVICE_ID,
            StorageObjectAccessConfiguration.CONTRACT_VERSION,
            StorageObjectAccess.class,
            storage));
        bindings.put("io.framework.messaging", new Binding<>(
            MessagingChannelAccessConfiguration.SERVICE_ID,
            MessagingChannelAccessConfiguration.CONTRACT_VERSION,
            MessagingChannelAccess.class,
            messaging));
        bindings.put("io.framework.workflow", new Binding<>(
            WorkflowDefinitionAccessConfiguration.SERVICE_ID,
            WorkflowDefinitionAccessConfiguration.CONTRACT_VERSION,
            WorkflowDefinitionAccess.class,
            workflow));
        bindings.put("io.framework.search", new Binding<>(
            SearchIndexAccessConfiguration.SERVICE_ID,
            SearchIndexAccessConfiguration.CONTRACT_VERSION,
            SearchIndexAccess.class,
            search));
        bindings.put("io.framework.reporting", new Binding<>(
            ReportingReportAccessConfiguration.SERVICE_ID,
            ReportingReportAccessConfiguration.CONTRACT_VERSION,
            ReportingReportAccess.class,
            reporting));
        bindings.put("io.framework.ai", new Binding<>(
            AiModelAccessConfiguration.SERVICE_ID,
            AiModelAccessConfiguration.CONTRACT_VERSION,
            AiModelAccess.class,
            ai));
        bindings.put("io.framework.device", new Binding<>(
            DeviceAccessConfiguration.SERVICE_ID,
            DeviceAccessConfiguration.CONTRACT_VERSION,
            DeviceAccess.class,
            device));
        this.byPluginId = Map.copyOf(bindings);
    }

    /** 归属插件进入 ACTIVE（安装 / 启用 / 恢复）后调用。 */
    public synchronized void registerForOwner(String pluginId) {
        Binding<?> binding = byPluginId.get(pluginId);
        if (binding != null)
            binding.register(registry);
        firstPartyConnectors.registerForOwner(pluginId);
    }

    /** 归属插件离开 ACTIVE（禁用 / 安装失败补偿 / 进程关闭）时调用。 */
    public synchronized void unregisterForOwner(String pluginId) {
        firstPartyConnectors.unregisterForOwner(pluginId);
        Binding<?> binding = byPluginId.get(pluginId);
        if (binding == null)
            return;
        binding.unregister(registry);
    }

    public boolean isRegisteredForOwner(String pluginId) {
        Binding<?> binding = byPluginId.get(pluginId);
        if (binding == null)
            return false;
        return registry.isRegistered(binding.serviceId, binding.contractVersion);
    }

    @PreDestroy
    public synchronized void unregisterAll() {
        for (String pluginId : byPluginId.keySet())
            unregisterForOwner(pluginId);
    }

    private static final class Binding<T> {
        private final String serviceId;
        private final String contractVersion;
        private final Class<T> serviceContract;
        private final T implementation;

        private Binding(String serviceId, String contractVersion,
                        Class<T> serviceContract, T implementation) {
            this.serviceId = serviceId;
            this.contractVersion = contractVersion;
            this.serviceContract = serviceContract;
            this.implementation = implementation;
        }

        private void register(PluginServiceRegistry registry) {
            if (!registry.isRegistered(serviceId, contractVersion))
                registry.register(serviceId, contractVersion, serviceContract, implementation);
        }

        private void unregister(PluginServiceRegistry registry) {
            if (registry.isRegistered(serviceId, contractVersion))
                registry.unregister(serviceId, contractVersion);
        }
    }
}
