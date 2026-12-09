package io.framework.core.plugin;

import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Process-local registry of host-owned Framework service implementations.
 * Registration is explicit; a service is never inferred from Spring bean names.
 */
@Component
public final class PluginServiceRegistry {
    private final Map<String, RegisteredService> services = new ConcurrentHashMap<>();

    public <T> void register(String serviceId, String contractVersion,
                             Class<T> serviceContract, T implementation) {
        validateServiceId(serviceId);
        SemanticVersion.parse(contractVersion);
        if (serviceContract == null || !serviceContract.isInterface()
            || !Modifier.isPublic(serviceContract.getModifiers())
            || !serviceContract.getPackageName().startsWith("io.framework.api.")
            || serviceContract.getClassLoader() != io.framework.api.plugin.PluginContext.class.getClassLoader())
            throw new IllegalArgumentException("Service contract must be a public framework-api interface");
        if (implementation == null || !serviceContract.isInstance(implementation))
            throw new IllegalArgumentException("Service implementation must implement its declared contract");
        RegisteredService registration =
            new RegisteredService(contractVersion, serviceContract, implementation);
        if (services.putIfAbsent(serviceId, registration) != null)
            throw new IllegalStateException("Framework service is already registered: " + serviceId);
    }

    public <T> Optional<T> resolve(String serviceId, String requiredVersion, Class<T> serviceContract) {
        RegisteredService registered = services.get(serviceId);
        if (registered == null || !registered.contractVersion().equals(requiredVersion))
            return Optional.empty();
        if (!registered.serviceContract().equals(serviceContract))
            throw new IllegalStateException("Registered service contract mismatch: " + serviceId);
        return Optional.of(serviceContract.cast(registered.implementation()));
    }

    public boolean isRegistered(String serviceId, String contractVersion) {
        RegisteredService registered = services.get(serviceId);
        return registered != null && registered.contractVersion().equals(contractVersion);
    }

    public void unregister(String serviceId, String expectedVersion) {
        RegisteredService registered = services.get(serviceId);
        if (registered == null) return;
        if (!registered.contractVersion().equals(expectedVersion))
            throw new IllegalStateException("Framework service version changed: " + serviceId);
        if (!services.remove(serviceId, registered))
            throw new IllegalStateException("Framework service changed during unregister: " + serviceId);
    }

    private static void validateServiceId(String serviceId) {
        if (serviceId == null || !serviceId.matches("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+$"))
            throw new IllegalArgumentException("Invalid Framework service ID");
    }

    private record RegisteredService(String contractVersion, Class<?> serviceContract,
                                     Object implementation) {}
}
