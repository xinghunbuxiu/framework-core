package io.framework.core.plugin;

import io.framework.api.plugin.PluginLifecycle;
import io.framework.api.plugin.PluginServiceExport;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Activates host contributions without knowing business plugin IDs or implementations. */
@Component
public class PluginServiceLifecycle {
    private final PluginServiceRegistry registry;
    private final PluginServiceCatalog catalog;
    private final List<PluginLifecycle> hooks;
    private final Set<String> activeOwners = new HashSet<>();
    private final Set<String> quiescingOwners = new HashSet<>();
    private final java.util.Map<String, List<PluginLifecycle>> enteredByOwner =
            new java.util.HashMap<>();
    private final java.util.Map<String, List<PluginServiceExport<?>>> registeredByOwner =
            new java.util.HashMap<>();

    public PluginServiceLifecycle(
            PluginServiceRegistry registry,
            PluginServiceCatalog catalog,
            List<PluginLifecycle> hooks) {
        this.registry = java.util.Objects.requireNonNull(registry, "registry");
        this.catalog = java.util.Objects.requireNonNull(catalog, "catalog");
        this.hooks = List.copyOf(hooks);
    }

    public synchronized void registerForOwner(String pluginId) {
        if (activeOwners.contains(pluginId)) return;
        if (enteredByOwner.containsKey(pluginId))
            throw new IllegalStateException(
                    "Previous plugin lifecycle cleanup is pending: " + pluginId);
        List<PluginServiceExport<?>> registered = new ArrayList<>();
        List<PluginLifecycle> enteredHooks = new ArrayList<>();
        enteredByOwner.put(pluginId, enteredHooks);
        registeredByOwner.put(pluginId, registered);
        try {
            for (PluginServiceExport<?> service : catalog.ownedBy(pluginId)) {
                register(service);
                registered.add(service);
            }
            for (PluginLifecycle hook : hooksFor(pluginId)) {
                enteredHooks.add(hook);
                hook.registerForOwner(pluginId);
            }
            activeOwners.add(pluginId);
            quiescingOwners.remove(pluginId);
        } catch (RuntimeException | LinkageError failure) {
            for (int index = enteredHooks.size() - 1; index >= 0; index--) {
                try {
                    enteredHooks.get(index).unregisterForOwner(pluginId);
                    enteredHooks.remove(index);
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            for (int index = registered.size() - 1; index >= 0; index--) {
                PluginServiceExport<?> service = registered.get(index);
                try {
                    registry.unregister(service.serviceId(), service.contractVersion());
                    registered.remove(index);
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            if (enteredHooks.isEmpty() && registered.isEmpty()) {
                enteredByOwner.remove(pluginId);
                registeredByOwner.remove(pluginId);
            }
            throw failure;
        }
    }

    public synchronized void unregisterForOwner(String pluginId) {
        if (!activeOwners.contains(pluginId) && !enteredByOwner.containsKey(pluginId)) {
            quiescingOwners.remove(pluginId);
            return;
        }
        RuntimeException failure = null;
        List<PluginLifecycle> currentHooks =
                enteredByOwner.getOrDefault(pluginId, new ArrayList<>());
        for (int index = currentHooks.size() - 1; index >= 0; index--) {
            try {
                currentHooks.get(index).unregisterForOwner(pluginId);
                currentHooks.remove(index);
            } catch (RuntimeException cleanup) {
                if (failure == null) failure = cleanup;
                else failure.addSuppressed(cleanup);
            }
        }
        // Retry only registrations this activation actually acquired, never a conflicting foreign
        // registration.
        List<PluginServiceExport<?>> registered =
                registeredByOwner.getOrDefault(pluginId, new ArrayList<>());
        for (int index = registered.size() - 1; index >= 0; index--) {
            PluginServiceExport<?> service = registered.get(index);
            try {
                registry.unregister(service.serviceId(), service.contractVersion());
                registered.remove(index);
            } catch (RuntimeException cleanup) {
                if (failure == null) failure = cleanup;
                else failure.addSuppressed(cleanup);
            }
        }
        if (failure != null) throw failure;
        activeOwners.remove(pluginId);
        enteredByOwner.remove(pluginId);
        registeredByOwner.remove(pluginId);
        quiescingOwners.remove(pluginId);
    }

    public synchronized void quiesceForOwner(String pluginId) {
        quiescingOwners.add(pluginId);
    }

    public boolean awaitServicesDrained(String pluginId, java.time.Duration timeout)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        for (PluginServiceExport<?> service : catalog.ownedBy(pluginId)) {
            if (!registry.awaitDrained(
                    service.serviceId(),
                    service.contractVersion(),
                    java.time.Duration.ofNanos(Math.max(0, deadline - System.nanoTime()))))
                return false;
        }
        return true;
    }

    public synchronized boolean isRegisteredForOwner(String pluginId) {
        List<PluginServiceExport<?>> services = catalog.ownedBy(pluginId);
        return activeOwners.contains(pluginId)
                && !quiescingOwners.contains(pluginId)
                && !services.isEmpty()
                && services.stream()
                        .allMatch(
                                service ->
                                        registry.isRegistered(
                                                service.serviceId(), service.contractVersion()));
    }

    @PreDestroy
    public synchronized void unregisterAll() {
        RuntimeException failure = null;
        Set<String> owners = new HashSet<>(activeOwners);
        owners.addAll(enteredByOwner.keySet());
        for (String pluginId : owners) {
            try {
                unregisterForOwner(pluginId);
            } catch (RuntimeException cleanup) {
                if (failure == null) failure = cleanup;
                else failure.addSuppressed(cleanup);
            }
        }
        if (failure != null) throw failure;
    }

    private <T> void register(PluginServiceExport<T> service) {
        registry.register(
                service.serviceId(),
                service.contractVersion(),
                service.serviceContract(),
                service.implementation());
    }

    private List<PluginLifecycle> hooksFor(String pluginId) {
        List<PluginLifecycle> result = new ArrayList<>(hooks);
        result.addAll(catalog.hooksFor(pluginId));
        return List.copyOf(result);
    }
}
