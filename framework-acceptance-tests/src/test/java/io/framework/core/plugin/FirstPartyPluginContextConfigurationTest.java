package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import java.util.List;
import org.junit.jupiter.api.Test;

class FirstPartyPluginContextConfigurationTest {
    private final PluginContextFactory factory =
            new FirstPartyPluginContextConfiguration().firstPartyPluginContextFactory();

    @Test
    void suppliesConfigurationOnlyEvenWhenServicesAreDeclared() {
        PluginManifest.ServiceRequirement required =
                new PluginManifest.ServiceRequirement("framework.secret.material", "1.0.0");
        PluginManifest manifest =
                new PluginManifest(
                        2,
                        "io.framework.integration",
                        "0.1.0-SNAPSHOT",
                        new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"),
                        List.of(),
                        List.of(required),
                        List.of());
        PluginContext context = factory.create("io.framework.integration", manifest);
        assertThat(context.configuration()).isEmpty();
        assertThatThrownBy(() -> context.service("framework.secret.material", Object.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ManifestBoundPluginContext");
    }
}
