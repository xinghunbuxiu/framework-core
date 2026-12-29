package io.framework.workflow.internal;

import io.framework.api.plugin.PluginServiceExport;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** workflow owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class WorkflowDefinitionAccessConfiguration {
    public static final String SERVICE_ID = WorkflowDefinitionAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = WorkflowDefinitionAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<WorkflowDefinitionAccess> workflowHostService(
            WorkflowDefinitionService implementation) {
        return new PluginServiceExport<>(
                "io.framework.workflow",
                SERVICE_ID,
                CONTRACT_VERSION,
                WorkflowDefinitionAccess.class,
                implementation);
    }
}
