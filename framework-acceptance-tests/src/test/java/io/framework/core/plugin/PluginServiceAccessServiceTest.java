package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PluginServiceAccessServiceTest {
    private static final String PLUGIN_ID = "org.example.consumer";
    private static final String SERVICE_ID = "framework.identity.read";
    private static final String VERSION = "1.0.0";

    @Test
    void retainedReferencesObserveRevocationAndRegrantWithoutAffectingAnotherConsumer() {
        PluginServiceGrantService grants = mock(PluginServiceGrantService.class);
        PluginServiceRegistry registry = new PluginServiceRegistry();
        AtomicBoolean granted = new AtomicBoolean(true);
        AtomicInteger calls = new AtomicInteger();
        when(grants.isGranted(PLUGIN_ID, SERVICE_ID, VERSION))
                .thenAnswer(invocation -> granted.get());
        when(grants.isGranted("company.other", SERVICE_ID, VERSION)).thenReturn(true);
        registry.register(
                SERVICE_ID,
                VERSION,
                PluginContext.class,
                new PluginContext() {
                    @Override
                    public <T> T service(String serviceId, Class<T> contract) {
                        return null;
                    }

                    @Override
                    public Map<String, String> configuration() {
                        calls.incrementAndGet();
                        return Map.of("result", "called");
                    }
                });
        var access =
                new PluginServiceAccessService(
                        grants, registry, new PluginServiceCatalog(List.of()));
        PluginManifest declaration = manifest(SERVICE_ID, VERSION);
        PluginContext retained =
                access.resolve(PLUGIN_ID, declaration, SERVICE_ID, PluginContext.class);
        PluginContext other =
                access.resolve("company.other", declaration, SERVICE_ID, PluginContext.class);
        assertThat(retained.configuration()).containsEntry("result", "called");
        granted.set(false);
        assertThatThrownBy(retained::configuration)
                .isInstanceOf(PluginServiceAccessService.PluginServiceAccessDeniedException.class);
        assertThat(calls).hasValue(1);
        assertThat(other.configuration()).containsEntry("result", "called");
        granted.set(true);
        assertThat(retained.configuration()).containsEntry("result", "called");
        registry.unregister(SERVICE_ID, VERSION);
        assertThatThrownBy(retained::configuration)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("stopping or unavailable");
    }

    @Test
    void resolvesOnlyWhenManifestGrantAndRegistryAllMatch() {
        PluginServiceGrantService grants = mock(PluginServiceGrantService.class);
        PluginServiceRegistry registry = new PluginServiceRegistry();
        PluginContext implementation =
                new PluginContext() {
                    @Override
                    public <T> T service(String serviceId, Class<T> contract) {
                        return null;
                    }

                    @Override
                    public Map<String, String> configuration() {
                        return Map.of("owner", "core");
                    }
                };
        registry.register(SERVICE_ID, VERSION, PluginContext.class, implementation);
        when(grants.isGranted(PLUGIN_ID, SERVICE_ID, VERSION)).thenReturn(true);

        PluginContext resolved =
                new PluginServiceAccessService(
                                grants, registry, new PluginServiceCatalog(java.util.List.of()))
                        .resolve(
                                PLUGIN_ID,
                                manifest(SERVICE_ID, VERSION),
                                SERVICE_ID,
                                PluginContext.class);

        assertThat(resolved.configuration()).containsEntry("owner", "core");
    }

    @Test
    void rejectsServiceNotDeclaredByManifestBeforeCheckingGrant() {
        PluginServiceGrantService grants = mock(PluginServiceGrantService.class);
        PluginServiceRegistry registry = new PluginServiceRegistry();
        PluginServiceAccessService access =
                new PluginServiceAccessService(
                        grants, registry, new PluginServiceCatalog(java.util.List.of()));

        assertThatThrownBy(
                        () ->
                                access.resolve(
                                        PLUGIN_ID,
                                        manifest("framework.identity.write", VERSION),
                                        SERVICE_ID,
                                        PluginContext.class))
                .isInstanceOf(PluginServiceAccessService.PluginServiceAccessDeniedException.class)
                .hasMessageContaining("does not declare");
    }

    @Test
    void rejectsServiceWithoutPlatformGrant() {
        PluginServiceGrantService grants = mock(PluginServiceGrantService.class);
        PluginServiceRegistry registry = new PluginServiceRegistry();
        when(grants.isGranted(PLUGIN_ID, SERVICE_ID, VERSION)).thenReturn(false);

        assertThatThrownBy(
                        () ->
                                new PluginServiceAccessService(
                                                grants,
                                                registry,
                                                new PluginServiceCatalog(java.util.List.of()))
                                        .resolve(
                                                PLUGIN_ID,
                                                manifest(SERVICE_ID, VERSION),
                                                SERVICE_ID,
                                                PluginContext.class))
                .isInstanceOf(PluginServiceAccessService.PluginServiceAccessDeniedException.class)
                .hasMessageContaining("has not granted");
    }

    @Test
    void rejectsServiceWhenRequiredVersionIsNotRegistered() {
        PluginServiceGrantService grants = mock(PluginServiceGrantService.class);
        PluginServiceRegistry registry = new PluginServiceRegistry();
        registry.register(
                SERVICE_ID,
                "2.0.0",
                PluginContext.class,
                new PluginContext() {
                    @Override
                    public <T> T service(String serviceId, Class<T> contract) {
                        return null;
                    }

                    @Override
                    public Map<String, String> configuration() {
                        return Map.of();
                    }
                });
        when(grants.isGranted(PLUGIN_ID, SERVICE_ID, VERSION)).thenReturn(true);

        assertThatThrownBy(
                        () ->
                                new PluginServiceAccessService(
                                                grants,
                                                registry,
                                                new PluginServiceCatalog(java.util.List.of()))
                                        .resolve(
                                                PLUGIN_ID,
                                                manifest(SERVICE_ID, VERSION),
                                                SERVICE_ID,
                                                PluginContext.class))
                .isInstanceOf(PluginServiceAccessService.PluginServiceAccessDeniedException.class)
                .hasMessageContaining("not registered");
    }

    private PluginManifest manifest(String serviceId, String version) {
        return new PluginManifest(
                2,
                PLUGIN_ID,
                "1.0.0",
                new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"),
                List.of(),
                List.of(new PluginManifest.ServiceRequirement(serviceId, version)),
                List.of());
    }
}
