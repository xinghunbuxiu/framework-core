package io.framework.core.plugin;

import io.framework.api.plugin.PluginLifecycle;
import io.framework.api.plugin.PluginServiceExport;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Runtime declarations owned by the loaded plugin package; the kernel lists no business plugins.
 */
@Component
public final class PluginServiceCatalog {
    private final Map<String, PluginServiceExport<?>> services = new LinkedHashMap<>();
    private final Map<String, List<PluginLifecycle>> pluginHooks = new LinkedHashMap<>();

    public PluginServiceCatalog(List<PluginServiceExport<?>> declarations) {
        for (PluginServiceExport<?> declaration : declarations) {
            validate(declaration);
            if (services.putIfAbsent(declaration.serviceId(), declaration) != null)
                throw new IllegalArgumentException(
                        "Duplicate plugin service declaration: " + declaration.serviceId());
        }
    }

    public synchronized AutoCloseable attach(
            String pluginId,
            List<PluginServiceExport<?>> declarations,
            List<PluginLifecycle> hooks) {
        if (pluginHooks.containsKey(pluginId))
            throw new IllegalStateException(
                    "Plugin runtime declarations already attached: " + pluginId);
        Set<String> local = new HashSet<>();
        for (PluginServiceExport<?> declaration : declarations) {
            validate(declaration);
            if (!pluginId.equals(declaration.ownerPluginId()))
                throw new IllegalArgumentException(
                        "Plugin may export services only under its own identity");
            if (!local.add(declaration.serviceId())
                    || services.containsKey(declaration.serviceId()))
                throw new IllegalArgumentException(
                        "Duplicate plugin service declaration: " + declaration.serviceId());
        }
        for (PluginServiceExport<?> declaration : declarations)
            services.put(declaration.serviceId(), declaration);
        pluginHooks.put(pluginId, List.copyOf(hooks));
        List<PluginServiceExport<?>> owned = List.copyOf(declarations);
        return () -> detach(pluginId, owned);
    }

    private synchronized void detach(String pluginId, List<PluginServiceExport<?>> declarations) {
        for (PluginServiceExport<?> declaration : declarations)
            services.remove(declaration.serviceId(), declaration);
        pluginHooks.remove(pluginId);
    }

    private static void validate(PluginServiceExport<?> declaration) {
        SemanticVersion.parse(declaration.contractVersion());
    }

    public synchronized List<PluginServiceExport<?>> ownedBy(String pluginId) {
        return services.values().stream()
                .filter(service -> service.ownerPluginId().equals(pluginId))
                .sorted(Comparator.comparing(PluginServiceExport::serviceId))
                .toList();
    }

    public synchronized List<PluginLifecycle> hooksFor(String pluginId) {
        return pluginHooks.getOrDefault(pluginId, List.of());
    }

    public synchronized void requireGrantAllowed(String pluginId, String serviceId) {
        PluginServiceExport<?> service = services.get(serviceId);
        if (service != null && !service.shared() && !service.ownerPluginId().equals(pluginId))
            throw new IllegalArgumentException(
                    "Service "
                            + serviceId
                            + " may only be granted to owning plugin "
                            + service.ownerPluginId());
    }
}
