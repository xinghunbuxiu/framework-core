package io.framework.core.plugin;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Process-local registry of host-owned Framework service implementations. Registration is explicit;
 * a service is never inferred from Spring bean names.
 */
@Component
public final class PluginServiceRegistry {
    private final Map<String, RegisteredService> services = new ConcurrentHashMap<>();

    public <T> void register(
            String serviceId, String contractVersion, Class<T> serviceContract, T implementation) {
        validateServiceId(serviceId);
        SemanticVersion.parse(contractVersion);
        if (serviceContract == null
                || !serviceContract.isInterface()
                || !Modifier.isPublic(serviceContract.getModifiers())
                || serviceContract.getClassLoader() == null)
            throw new IllegalArgumentException(
                    "Service contract must be a public plugin/platform interface");
        if (implementation == null || !serviceContract.isInstance(implementation))
            throw new IllegalArgumentException(
                    "Service implementation must implement its declared contract");
        RegisteredService registration =
                new RegisteredService(contractVersion, serviceContract, implementation);
        if (services.putIfAbsent(serviceId, registration) != null)
            throw new IllegalStateException(
                    "Framework service is already registered: " + serviceId);
    }

    public <T> Optional<T> resolve(
            String serviceId, String requiredVersion, Class<T> serviceContract) {
        RegisteredService registered = services.get(serviceId);
        if (registered == null
                || !registered.contractVersion().equals(requiredVersion)
                || !registered.accepting()) return Optional.empty();
        if (!registered.serviceContract().equals(serviceContract)) {
            if (!registered.serviceContract().getName().equals(serviceContract.getName()))
                throw new IllegalStateException(
                        "Registered service contract mismatch: " + serviceId);
            return Optional.of(
                    PluginServiceBridge.create(
                            serviceContract, registered.serviceContract(), registered.guarded()));
        }
        return Optional.of(serviceContract.cast(registered.guarded()));
    }

    public boolean isRegistered(String serviceId, String contractVersion) {
        RegisteredService registered = services.get(serviceId);
        return registered != null
                && registered.contractVersion().equals(contractVersion)
                && registered.accepting();
    }

    public void unregister(String serviceId, String expectedVersion) {
        RegisteredService registered = services.get(serviceId);
        if (registered == null) return;
        if (!registered.contractVersion().equals(expectedVersion))
            throw new IllegalStateException("Framework service version changed: " + serviceId);
        registered.retire();
        if (!services.remove(serviceId, registered))
            throw new IllegalStateException(
                    "Framework service changed during unregister: " + serviceId);
    }

    /**
     * Stops new calls, including calls through previously resolved references, then drains admitted
     * calls.
     */
    public boolean awaitDrained(String serviceId, String version, Duration timeout)
            throws InterruptedException {
        RegisteredService registered = services.get(serviceId);
        if (registered == null) return true;
        if (!registered.contractVersion().equals(version))
            throw new IllegalStateException("Service version changed");
        return registered.awaitDrained(timeout);
    }

    private static void validateServiceId(String serviceId) {
        if (serviceId == null || !serviceId.matches("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+$"))
            throw new IllegalArgumentException("Invalid Framework service ID");
    }

    private static final class RegisteredService {
        private final String contractVersion;
        private final Class<?> serviceContract;
        private final Object guarded;
        private boolean accepting = true;
        private int inFlight;

        RegisteredService(String version, Class<?> contract, Object implementation) {
            contractVersion = version;
            serviceContract = contract;
            guarded =
                    Proxy.newProxyInstance(
                            contract.getClassLoader(),
                            new Class<?>[] {contract},
                            (self, method, arguments) -> {
                                if (method.getDeclaringClass() == Object.class) {
                                    return switch (method.getName()) {
                                        case "equals" -> self == arguments[0];
                                        case "hashCode" -> System.identityHashCode(self);
                                        case "toString" -> "Plugin service: " + contract.getName();
                                        default ->
                                                throw new IllegalStateException(
                                                        "Unsupported Object method");
                                    };
                                }
                                synchronized (this) {
                                    if (!accepting)
                                        throw new IllegalStateException(
                                                "Plugin service is stopping or unavailable");
                                    inFlight++;
                                }
                                try {
                                    return method.invoke(implementation, arguments);
                                } catch (InvocationTargetException failure) {
                                    throw failure.getCause();
                                } finally {
                                    synchronized (this) {
                                        inFlight--;
                                        notifyAll();
                                    }
                                }
                            });
        }

        String contractVersion() {
            return contractVersion;
        }

        Class<?> serviceContract() {
            return serviceContract;
        }

        Object guarded() {
            return guarded;
        }

        synchronized boolean accepting() {
            return accepting;
        }

        synchronized void retire() {
            accepting = false;
            if (inFlight != 0)
                throw new IllegalStateException("Plugin service calls have not drained");
        }

        synchronized boolean awaitDrained(Duration timeout) throws InterruptedException {
            accepting = false;
            long deadline = System.nanoTime() + timeout.toNanos();
            while (inFlight != 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) return false;
                java.util.concurrent.TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
            return true;
        }
    }
}
