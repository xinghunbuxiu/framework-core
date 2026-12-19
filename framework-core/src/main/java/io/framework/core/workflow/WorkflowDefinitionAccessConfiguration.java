package io.framework.core.workflow;

/**
 * 工作流定义 Host store SPI 标识。
 * 实际注册由 {@link io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle}
 * 在归属插件 ACTIVE 时完成。
 */
public final class WorkflowDefinitionAccessConfiguration {
    public static final String SERVICE_ID = "framework.workflow.definition";
    public static final String CONTRACT_VERSION = "1.0.0";

    private WorkflowDefinitionAccessConfiguration() {}
}
