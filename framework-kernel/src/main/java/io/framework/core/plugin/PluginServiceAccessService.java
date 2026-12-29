package io.framework.core.plugin;

import io.framework.api.plugin.PluginManifest;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import org.springframework.stereotype.Service;

/**
 * Resolves a plugin capability only when its manifest requests the exact contract version, the
 * platform has granted it, and the host registered it.
 */
@Service
public class PluginServiceAccessService {
    private final PluginServiceGrantService grants;
    private final PluginServiceRegistry registry;
    private final PluginServiceCatalog hostServices;

    public PluginServiceAccessService(
            PluginServiceGrantService grants,
            PluginServiceRegistry registry,
            PluginServiceCatalog hostServices) {
        this.grants = grants;
        this.registry = registry;
        this.hostServices = hostServices;
    }

    public <T> T resolve(
            String pluginId, PluginManifest manifest, String serviceId, Class<T> serviceContract) {
        if (pluginId == null || pluginId.isBlank() || manifest == null)
            throw new IllegalArgumentException("Plugin identity and manifest are required");
        if (serviceId == null || serviceId.isBlank())
            throw new IllegalArgumentException("Service ID is required");
        hostServices.requireGrantAllowed(pluginId, serviceId);
        PluginManifest.ServiceRequirement requirement =
                manifest.requiredServices().stream()
                        .filter(item -> item.serviceId().equals(serviceId))
                        .findFirst()
                        .orElseThrow(
                                () ->
                                        new PluginServiceAccessDeniedException(
                                                "Plugin manifest does not declare service: "
                                                        + serviceId));
        requireGrant(pluginId, serviceId, requirement.contractVersion());
        T implementation =
                registry.resolve(serviceId, requirement.contractVersion(), serviceContract)
                        .orElseThrow(
                                () ->
                                        new PluginServiceAccessDeniedException(
                                                "Framework service is not registered at the required version: "
                                                        + serviceId));
        // The reference belongs to this consumer, not just to the globally registered service.
        // A committed revocation blocks future admissions through previously cached references.
        return serviceContract.cast(
                Proxy.newProxyInstance(
                        serviceContract.getClassLoader(),
                        new Class<?>[] {serviceContract},
                        (self, method, arguments) -> {
                            if (method.getDeclaringClass() == Object.class) {
                                return switch (method.getName()) {
                                    case "equals" -> self == arguments[0];
                                    case "hashCode" -> System.identityHashCode(self);
                                    case "toString" ->
                                            "Plugin service access: " + pluginId + "/" + serviceId;
                                    default ->
                                            throw new IllegalStateException(
                                                    "Unsupported Object method");
                                };
                            }
                            hostServices.requireGrantAllowed(pluginId, serviceId);
                            requireGrant(pluginId, serviceId, requirement.contractVersion());
                            try {
                                return method.invoke(implementation, arguments);
                            } catch (InvocationTargetException failure) {
                                throw failure.getCause();
                            }
                        }));
    }

    private void requireGrant(String pluginId, String serviceId, String contractVersion) {
        if (!grants.isGranted(pluginId, serviceId, contractVersion))
            throw new PluginServiceAccessDeniedException(
                    "Platform has not granted service: " + serviceId);
    }

    public static class PluginServiceAccessDeniedException extends RuntimeException {
        public PluginServiceAccessDeniedException(String message) {
            super(message);
        }
    }
}
