package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ManifestBoundPluginContextTest {
    private static final String PLUGIN_ID = "io.example.context";
    private static final String DECLARED_SERVICE = "framework.identity.read";
    private static final String VERSION = "1.0.0";

    @Test
    void resolvesDeclaredServiceOnlyAfterPlatformGrantAndRegistryMatch() {
        PluginServiceGrantService grants = mock(PluginServiceGrantService.class);
        PluginServiceRegistry registry = new PluginServiceRegistry();
        PluginContext implementation = context(Map.of("source", "registry"));
        registry.register(DECLARED_SERVICE, VERSION, PluginContext.class, implementation);
        when(grants.isGranted(PLUGIN_ID, DECLARED_SERVICE, VERSION)).thenReturn(true);

        PluginContext context =
                new ManifestBoundPluginContext(
                        PLUGIN_ID,
                        context(Map.of("configuration", "host")),
                        manifest(),
                        new PluginServiceAccessService(
                                grants, registry, new PluginServiceCatalog(java.util.List.of())));

        assertThat(context.service(DECLARED_SERVICE, PluginContext.class).configuration())
                .containsEntry("source", "registry");
        assertThat(context.configuration()).containsEntry("configuration", "host");
    }

    @Test
    void rejectsServiceNotDeclaredByManifest() {
        PluginServiceGrantService grants = mock(PluginServiceGrantService.class);
        PluginContext context =
                new ManifestBoundPluginContext(
                        PLUGIN_ID,
                        context(Map.of()),
                        manifest(),
                        new PluginServiceAccessService(
                                grants,
                                new PluginServiceRegistry(),
                                new PluginServiceCatalog(java.util.List.of())));

        assertThatThrownBy(() -> context.service("framework.identity.write", PluginContext.class))
                .isInstanceOf(PluginServiceAccessService.PluginServiceAccessDeniedException.class)
                .hasMessageContaining("does not declare");
    }

    @Test
    void deniesDeclaredServiceWithoutPlatformGrant() {
        PluginServiceGrantService grants = mock(PluginServiceGrantService.class);
        when(grants.isGranted(PLUGIN_ID, DECLARED_SERVICE, VERSION)).thenReturn(false);
        PluginContext context =
                new ManifestBoundPluginContext(
                        PLUGIN_ID,
                        context(Map.of()),
                        manifest(),
                        new PluginServiceAccessService(
                                grants,
                                new PluginServiceRegistry(),
                                new PluginServiceCatalog(java.util.List.of())));

        assertThatThrownBy(() -> context.service(DECLARED_SERVICE, PluginContext.class))
                .isInstanceOf(PluginServiceAccessService.PluginServiceAccessDeniedException.class)
                .hasMessageContaining("has not granted");
    }

    @Test
    void rejectsBootstrapClassloaderContractTypes() {
        PluginServiceGrantService grants = mock(PluginServiceGrantService.class);
        PluginContext context =
                new ManifestBoundPluginContext(
                        PLUGIN_ID,
                        context(Map.of()),
                        manifest(),
                        new PluginServiceAccessService(
                                grants,
                                new PluginServiceRegistry(),
                                new PluginServiceCatalog(java.util.List.of())));

        assertThatThrownBy(() -> context.service(DECLARED_SERVICE, Runnable.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("public platform or own-plugin");
    }

    private PluginContext context(Map<String, String> configuration) {
        return new PluginContext() {
            @Override
            public <T> T service(String serviceId, Class<T> contract) {
                throw new AssertionError("Service resolution must be owned by the Framework");
            }

            @Override
            public Map<String, String> configuration() {
                return configuration;
            }
        };
    }

    private PluginManifest manifest() {
        var schema = JsonNodeFactory.instance.objectNode().put("type", "object");
        var entry =
                new NodeManifest.Entry(
                        "identity.read",
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        schema,
                        schema);
        var contribution =
                new PluginManifest.NodeContributionDescriptor(
                        "identity", "APP.example/IDENTITY", List.of(entry));
        return new PluginManifest(
                2,
                PLUGIN_ID,
                "1.0.0",
                new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"),
                List.of(),
                List.of(new PluginManifest.ServiceRequirement(DECLARED_SERVICE, VERSION)),
                List.of(contribution));
    }
}
