package io.framework.core.plugin;

import io.framework.api.plugin.PluginManifest;
import org.springframework.stereotype.Service;

/**
 * Resolves a plugin capability only when its manifest requests the exact
 * contract version, the platform has granted it, and the host registered it.
 */
@Service
public class PluginServiceAccessService {
    private final PluginServiceGrantService grants;
    private final PluginServiceRegistry registry;
    private final PluginServiceCatalog hostServices;

    public PluginServiceAccessService(PluginServiceGrantService grants,
                                      PluginServiceRegistry registry,
                                      PluginServiceCatalog hostServices) {
        this.grants = grants;
        this.registry = registry;
        this.hostServices = hostServices;
    }

    public <T> T resolve(String pluginId, PluginManifest manifest,
                         String serviceId, Class<T> serviceContract) {
        if (pluginId == null || pluginId.isBlank() || manifest == null)
            throw new IllegalArgumentException("Plugin identity and manifest are required");
        if (serviceId == null || serviceId.isBlank())
            throw new IllegalArgumentException("Service ID is required");
        hostServices.requireGrantAllowed(pluginId, serviceId);
        PluginManifest.ServiceRequirement requirement = manifest.requiredServices().stream()
            .filter(item -> item.serviceId().equals(serviceId))
            .findFirst()
            .orElseThrow(() -> new PluginServiceAccessDeniedException(
                "Plugin manifest does not declare service: " + serviceId));
        if (!grants.isGranted(pluginId, serviceId, requirement.contractVersion()))
            throw new PluginServiceAccessDeniedException(
                "Platform has not granted service: " + serviceId);
        return registry.resolve(serviceId, requirement.contractVersion(), serviceContract)
            .orElseThrow(() -> new PluginServiceAccessDeniedException(
                "Framework service is not registered at the required version: " + serviceId));
    }

    public static class PluginServiceAccessDeniedException extends RuntimeException {
        public PluginServiceAccessDeniedException(String message) { super(message); }
    }
}
