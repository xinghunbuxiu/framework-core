package io.framework.core.plugin;

import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FirstPartyPluginContextConfigurationTest {
    private final PluginContextFactory factory =
        new FirstPartyPluginContextConfiguration().serviceFreeFirstPartyPluginContextFactory();

    @Test
    void allowsServiceFreeFirstPartyPlugins() {
        PluginManifest manifest = new PluginManifest(2, "io.framework.integration", "0.1.0-SNAPSHOT",
            new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"),
            List.of(), List.of(), List.of());
        PluginContext context = factory.create("io.framework.integration", manifest);
        assertThat(context.configuration()).isEmpty();
        assertThatThrownBy(() -> context.service("anything", Object.class))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsPluginsThatRequireServices() {
        PluginManifest.ServiceRequirement required = new PluginManifest.ServiceRequirement(
            "framework.identity.read", "1.0.0");
        PluginManifest manifest = new PluginManifest(2, "io.example.needs-service", "1.0.0",
            new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"),
            List.of(), List.of(required), List.of());
        assertThatThrownBy(() -> factory.create("io.example.needs-service", manifest))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("no required services");
    }
}
