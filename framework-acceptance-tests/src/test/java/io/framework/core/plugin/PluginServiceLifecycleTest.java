package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginLifecycle;
import io.framework.api.plugin.PluginServiceExport;
import java.util.List;
import org.junit.jupiter.api.Test;

class PluginServiceLifecycleTest {
    private static final String OWNER = "company.new-plugin";
    private static final String SERVICE = "company.new-plugin.store";
    private static final String VERSION = "1.0.0";

    private PluginServiceExport<PluginContext> definition(String serviceId) {
        return new PluginServiceExport<>(
                OWNER, serviceId, VERSION, PluginContext.class, mock(PluginContext.class));
    }

    @Test
    void discoversPreviouslyUnknownOwnerAndMultipleServicesWithoutKernelChanges() {
        PluginServiceRegistry registry = new PluginServiceRegistry();
        PluginServiceCatalog catalog =
                new PluginServiceCatalog(
                        List.of(definition(SERVICE), definition("company.new-plugin.query")));
        PluginLifecycle hook = mock(PluginLifecycle.class);
        PluginServiceLifecycle lifecycle =
                new PluginServiceLifecycle(registry, catalog, List.of(hook));

        lifecycle.registerForOwner(OWNER);
        lifecycle.registerForOwner(OWNER);

        assertThat(lifecycle.isRegisteredForOwner(OWNER)).isTrue();
        assertThat(registry.resolve(SERVICE, VERSION, PluginContext.class)).isPresent();
        verify(hook, times(1)).registerForOwner(OWNER);
        lifecycle.unregisterForOwner(OWNER);
        assertThat(registry.isRegistered(SERVICE, VERSION)).isFalse();
        assertThat(lifecycle.isRegisteredForOwner(OWNER)).isFalse();
        verify(hook).unregisterForOwner(OWNER);
    }

    @Test
    void refusesForeignOwnerAndDuplicateServiceDeclarations() {
        PluginServiceCatalog catalog = new PluginServiceCatalog(List.of(definition(SERVICE)));
        assertThatThrownBy(() -> catalog.requireGrantAllowed("company.foreign", SERVICE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("owning plugin");
        assertThatThrownBy(
                        () ->
                                new PluginServiceCatalog(
                                        List.of(definition(SERVICE), definition(SERVICE))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate");
    }

    @Test
    void rollsBackServicesAndPartiallyEnteredHooksWhenActivationFails() {
        PluginServiceRegistry registry = new PluginServiceRegistry();
        PluginLifecycle hook = mock(PluginLifecycle.class);
        doThrow(new IllegalStateException("activation failed")).when(hook).registerForOwner(OWNER);
        PluginServiceLifecycle lifecycle =
                new PluginServiceLifecycle(
                        registry,
                        new PluginServiceCatalog(List.of(definition(SERVICE))),
                        List.of(hook));

        assertThatThrownBy(() -> lifecycle.registerForOwner(OWNER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("activation failed");
        verify(hook).unregisterForOwner(OWNER);
        assertThat(registry.isRegistered(SERVICE, VERSION)).isFalse();
        assertThat(lifecycle.isRegisteredForOwner(OWNER)).isFalse();
    }

    @Test
    void doesNotAdoptOrRemoveSomeoneElsesRegistration() {
        PluginServiceRegistry registry = new PluginServiceRegistry();
        PluginContext existing = mock(PluginContext.class);
        registry.register(SERVICE, VERSION, PluginContext.class, existing);
        PluginContext originalRegistration =
                registry.resolve(SERVICE, VERSION, PluginContext.class).orElseThrow();
        PluginServiceLifecycle lifecycle =
                new PluginServiceLifecycle(
                        registry,
                        new PluginServiceCatalog(List.of(definition(SERVICE))),
                        List.of());

        assertThatThrownBy(() -> lifecycle.registerForOwner(OWNER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already registered");
        lifecycle.unregisterForOwner(OWNER);
        assertThat(registry.resolve(SERVICE, VERSION, PluginContext.class))
                .containsSame(originalRegistration);
    }

    @Test
    void retainsFailedActivationCleanupForRetryAndQuiescesWithoutRevokingAdmittedServices() {
        PluginServiceRegistry registry = new PluginServiceRegistry();
        PluginLifecycle hook = mock(PluginLifecycle.class);
        doThrow(new IllegalStateException("activate")).when(hook).registerForOwner(OWNER);
        doThrow(new IllegalStateException("cleanup"))
                .doNothing()
                .when(hook)
                .unregisterForOwner(OWNER);
        PluginServiceLifecycle lifecycle =
                new PluginServiceLifecycle(
                        registry,
                        new PluginServiceCatalog(List.of(definition(SERVICE))),
                        List.of(hook));
        assertThatThrownBy(() -> lifecycle.registerForOwner(OWNER)).hasMessage("activate");
        assertThat(registry.isRegistered(SERVICE, VERSION)).isFalse();
        assertThatThrownBy(() -> lifecycle.registerForOwner(OWNER))
                .hasMessageContaining("cleanup is pending");
        lifecycle.unregisterForOwner(OWNER);
        verify(hook, times(2)).unregisterForOwner(OWNER);
        doNothing().when(hook).registerForOwner(OWNER);
        lifecycle.registerForOwner(OWNER);
        lifecycle.quiesceForOwner(OWNER);
        assertThat(lifecycle.isRegisteredForOwner(OWNER)).isFalse();
        assertThat(registry.resolve(SERVICE, VERSION, PluginContext.class)).isPresent();
        lifecycle.unregisterForOwner(OWNER);
        assertThat(registry.resolve(SERVICE, VERSION, PluginContext.class)).isEmpty();
    }

    @Test
    void emptyHostDeploymentWorksWithoutAnyBusinessPlugin() {
        PluginServiceLifecycle lifecycle =
                new PluginServiceLifecycle(
                        new PluginServiceRegistry(),
                        new PluginServiceCatalog(List.of()),
                        List.of());
        lifecycle.registerForOwner(OWNER);
        assertThat(lifecycle.isRegisteredForOwner(OWNER)).isFalse();
        lifecycle.unregisterAll();
    }

    @Test
    void failedHookCleanupStillClosesServiceAccessAndCanBeRetried() {
        PluginServiceRegistry registry = new PluginServiceRegistry();
        PluginLifecycle hook = mock(PluginLifecycle.class);
        PluginServiceLifecycle lifecycle =
                new PluginServiceLifecycle(
                        registry,
                        new PluginServiceCatalog(List.of(definition(SERVICE))),
                        List.of(hook));
        lifecycle.registerForOwner(OWNER);
        doThrow(new IllegalStateException("cleanup failed"))
                .doNothing()
                .when(hook)
                .unregisterForOwner(OWNER);

        assertThatThrownBy(() -> lifecycle.unregisterForOwner(OWNER))
                .isInstanceOf(IllegalStateException.class);
        assertThat(registry.isRegistered(SERVICE, VERSION)).isFalse();
        lifecycle.unregisterForOwner(OWNER);
        verify(hook, times(2)).unregisterForOwner(OWNER);
    }
}
