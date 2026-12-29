package io.framework.api.plugin;

import java.util.Objects;

/**
 * Plugin-owned service declaration, discovered in the installed plugin container. Private services
 * allow only the owning plugin; shared services still require a consumer's manifest declaration and
 * durable grant. A declaration never grants access.
 */
public record PluginServiceExport<T>(
        String ownerPluginId,
        String serviceId,
        String contractVersion,
        Class<T> serviceContract,
        T implementation,
        boolean shared) {
    public PluginServiceExport(
            String ownerPluginId,
            String serviceId,
            String contractVersion,
            Class<T> serviceContract,
            T implementation) {
        this(ownerPluginId, serviceId, contractVersion, serviceContract, implementation, false);
    }

    public PluginServiceExport {
        if (ownerPluginId == null
                || !ownerPluginId.matches("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9-]*)+$"))
            throw new IllegalArgumentException("Invalid host service owner plugin ID");
        if (serviceId == null || !serviceId.matches("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+$"))
            throw new IllegalArgumentException("Invalid host service ID");
        Objects.requireNonNull(contractVersion, "contractVersion");
        Objects.requireNonNull(serviceContract, "serviceContract");
        if (!serviceContract.isInterface()
                || !java.lang.reflect.Modifier.isPublic(serviceContract.getModifiers())
                || implementation == null
                || !serviceContract.isInstance(implementation))
            throw new IllegalArgumentException("Host service must implement a public interface");
    }
}
