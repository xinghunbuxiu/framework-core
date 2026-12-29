package io.framework.api.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.PluginManifest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ManifestImmutabilityTest {

    @Test
    void nodeManifestCopiesCallerOwnedEntries() {
        List<NodeManifest.Entry> entries = new ArrayList<>();
        NodeManifest manifest = new NodeManifest("1", UUID.randomUUID(), "APP.DEMO", entries);

        entries.add(entry("demo.late"));

        assertThat(manifest.entries()).isEmpty();
        assertThatThrownBy(() -> manifest.entries().add(entry("demo.mutate")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void pluginManifestAndContributionCopyCallerOwnedLists() {
        List<NodeManifest.Entry> entries = new ArrayList<>(List.of(entry("demo.read")));
        PluginManifest.NodeContributionDescriptor contribution =
                new PluginManifest.NodeContributionDescriptor("resource", "APP.DEMO", entries);
        List<PluginManifest.PluginDependency> dependencies = new ArrayList<>();
        List<PluginManifest.ServiceRequirement> services = new ArrayList<>();
        List<PluginManifest.NodeContributionDescriptor> contributions =
                new ArrayList<>(List.of(contribution));
        PluginManifest manifest =
                new PluginManifest(
                        2,
                        "io.example.demo",
                        "1.0.0",
                        new PluginManifest.ApiVersionRange("0.1.0", "1.0.0"),
                        dependencies,
                        services,
                        contributions);

        entries.clear();
        dependencies.add(new PluginManifest.PluginDependency("io.example.base", "1.0.0", "2.0.0"));
        services.add(new PluginManifest.ServiceRequirement("framework.identity.read", "1.0.0"));
        contributions.clear();

        assertThat(contribution.entries()).hasSize(1);
        assertThat(manifest.dependencies()).isEmpty();
        assertThat(manifest.requiredServices()).isEmpty();
        assertThat(manifest.nodeContributions()).containsExactly(contribution);
        assertThatThrownBy(() -> manifest.nodeContributions().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private static NodeManifest.Entry entry(String action) {
        return new NodeManifest.Entry(
                action,
                NodeManifest.Exposure.EXTERNAL,
                NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                null,
                null);
    }
}
