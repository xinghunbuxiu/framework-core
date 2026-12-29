package io.framework.core.plugin;

import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Core-enforced plugin context. Service resolution always passes through the durable grant and host
 * registry check; the delegate supplies configuration only.
 */
final class ManifestBoundPluginContext implements PluginContext {
    private final String pluginId;
    private final PluginContext delegate;
    private final PluginManifest manifest;
    private final PluginServiceAccessService serviceAccess;
    private final Set<String> declaredServiceIds;
    private PluginApplicationFactory applicationFactory;
    private ClassLoader pluginLoader;

    ManifestBoundPluginContext(
            String pluginId,
            PluginContext delegate,
            PluginManifest manifest,
            PluginServiceAccessService serviceAccess) {
        if (pluginId == null
                || pluginId.isBlank()
                || delegate == null
                || manifest == null
                || serviceAccess == null)
            throw new IllegalArgumentException(
                    "Plugin identity, context, manifest and service access are required");
        this.pluginId = pluginId;
        this.delegate = delegate;
        this.manifest = manifest;
        this.serviceAccess = serviceAccess;
        this.declaredServiceIds =
                manifest.requiredServices().stream()
                        .map(PluginManifest.ServiceRequirement::serviceId)
                        .collect(Collectors.toUnmodifiableSet());
    }

    ManifestBoundPluginContext(
            String pluginId,
            PluginContext delegate,
            PluginManifest manifest,
            PluginServiceAccessService access,
            PluginApplicationFactory factory) {
        this(pluginId, delegate, manifest, access);
        this.applicationFactory = factory;
    }

    PluginApplicationFactory.PluginApplication initializeRuntime(
            ClassLoader loader, java.util.Collection<Class<?>> configurations) {
        this.pluginLoader = loader;
        if (applicationFactory == null)
            if (configurations.isEmpty()) return null;
            else throw new PluginLoadException("Plugin runtime container is not configured");
        return applicationFactory.open(pluginId, loader, configurations);
    }

    @Override
    public <T> T service(String serviceId, Class<T> serviceContract) {
        if (serviceId == null || serviceId.isBlank())
            throw new IllegalArgumentException("Service ID is required");
        if (serviceContract == null
                || !serviceContract.isInterface()
                || !Modifier.isPublic(serviceContract.getModifiers())
                || serviceContract.getClassLoader() == null
                || (serviceContract.getClassLoader() != PluginContext.class.getClassLoader()
                        && serviceContract.getClassLoader() != pluginLoader)) {
            throw new IllegalArgumentException(
                    "Plugin service contract must be a public platform or own-plugin interface");
        }
        if (!declaredServiceIds.contains(serviceId))
            throw new PluginServiceAccessService.PluginServiceAccessDeniedException(
                    "Plugin manifest does not declare required service: " + serviceId);
        return serviceAccess.resolve(pluginId, manifest, serviceId, serviceContract);
    }

    @Override
    public Map<String, String> configuration() {
        return Map.copyOf(delegate.configuration());
    }
}
