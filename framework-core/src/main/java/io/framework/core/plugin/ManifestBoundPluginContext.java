package io.framework.core.plugin;

import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;

import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Prevents a plugin from requesting service IDs absent from its scanned manifest.
 * This is a declaration boundary, not an authorization grant: the host-provided
 * delegate must still enforce platform grants and service registration.
 */
final class ManifestBoundPluginContext implements PluginContext {
    private final PluginContext delegate;
    private final Set<String> declaredServiceIds;

    ManifestBoundPluginContext(PluginContext delegate, PluginManifest manifest) {
        if (delegate == null || manifest == null)
            throw new IllegalArgumentException("Plugin context and manifest are required");
        this.delegate = delegate;
        this.declaredServiceIds = manifest.requiredServices().stream()
            .map(PluginManifest.ServiceRequirement::serviceId)
            .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public <T> T service(String serviceId, Class<T> serviceContract) {
        if (serviceId == null || serviceId.isBlank())
            throw new IllegalArgumentException("Service ID is required");
        if (serviceContract == null || !serviceContract.isInterface()
            || !Modifier.isPublic(serviceContract.getModifiers())
            || !serviceContract.getPackageName().startsWith("io.framework.api.")
            || serviceContract.getClassLoader() != PluginContext.class.getClassLoader()) {
            throw new IllegalArgumentException(
                "Plugin service contract must be an interface from framework-api");
        }
        if (!declaredServiceIds.contains(serviceId))
            throw new PluginServiceAccessDeniedException(
                "Plugin manifest does not declare required service: " + serviceId);
        T service = delegate.service(serviceId, serviceContract);
        if (service == null)
            throw new PluginServiceAccessDeniedException(
                "Required service is not granted or registered: " + serviceId);
        if (!serviceContract.isInstance(service))
            throw new IllegalStateException(
                "Host returned an incompatible service implementation: " + serviceId);
        return service;
    }

    @Override
    public Map<String, String> configuration() {
        return Map.copyOf(delegate.configuration());
    }

    static final class PluginServiceAccessDeniedException extends RuntimeException {
        PluginServiceAccessDeniedException(String message) {
            super(message);
        }
    }
}
