package io.framework.core.plugin;

import io.framework.api.security.AuthenticatedContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import io.framework.core.auth.authorization.PlatformAdministratorGuard;
import org.springframework.stereotype.Service;

/**
 * Authenticated administrative facade for plugin lifecycle operations.
 * Runtime coordination remains internal and never accepts caller identity as data.
 */
@Service
public class PluginRuntimeAdministrationService {
    private final PluginRuntimeCoordinator coordinator;
    private final PluginInstallationService installations;
    private final PlatformAdministratorGuard administrators;
    private final ObjectProvider<PluginArtifactPipeline> pipelines;
    private final ObjectProvider<PluginContextFactory> contextFactories;
    private final String frameworkApiVersion;

    public PluginRuntimeAdministrationService(PluginRuntimeCoordinator coordinator,
                                              PluginInstallationService installations,
                                              PlatformAdministratorGuard administrators,
                                              ObjectProvider<PluginArtifactPipeline> pipelines,
                                              ObjectProvider<PluginContextFactory> contextFactories,
                                              @Value("${framework.plugin.framework-api-version:}") String frameworkApiVersion) {
        this.coordinator = coordinator;
        this.installations = installations;
        this.administrators = administrators;
        this.pipelines = pipelines;
        this.contextFactories = contextFactories;
        this.frameworkApiVersion = frameworkApiVersion;
    }

    public OperationResult enable(String pluginId, long expectedRevision, AuthenticatedContext actor) {
        administrators.requireHumanAdministrator(actor);
        PluginArtifactPipeline pipeline = pipelines.getIfAvailable();
        PluginContextFactory contextFactory = contextFactories.getIfAvailable();
        coordinator.enable(pluginId, expectedRevision, pipeline, frameworkApiVersion, contextFactory);
        return result(pluginId, true);
    }

    public OperationResult disable(String pluginId, long expectedRevision, AuthenticatedContext actor) {
        administrators.requireHumanAdministrator(actor);
        boolean completed = coordinator.disable(pluginId, expectedRevision);
        return result(pluginId, completed);
    }

    public OperationResult retryCleanup(String pluginId, long expectedRevision, AuthenticatedContext actor) {
        administrators.requireHumanAdministrator(actor);
        boolean completed = coordinator.retryPendingCleanup(pluginId, expectedRevision);
        return result(pluginId, completed);
    }

    public OperationResult uninstall(String pluginId, long expectedRevision, AuthenticatedContext actor) {
        administrators.requireHumanAdministrator(actor);
        boolean completed = coordinator.uninstall(pluginId, expectedRevision);
        return result(pluginId, completed);
    }

    private OperationResult result(String pluginId, boolean completed) {
        var installation = installations.findRequired(pluginId);
        return new OperationResult(installation.pluginId(), installation.status(),
            installation.revision(), completed);
    }

    public record OperationResult(String pluginId, String status, long revision, boolean completed) {}
}
