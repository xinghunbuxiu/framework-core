package io.framework.api.plugin;

import io.framework.api.node.NodeManifest;
import java.util.List;

public record PluginManifest(
        int schemaVersion,
        String pluginId,
        String pluginVersion,
        ApiVersionRange frameworkApi,
        List<PluginDependency> dependencies,
        List<ServiceRequirement> requiredServices,
        List<NodeContributionDescriptor> nodeContributions) {
    public PluginManifest {
        dependencies = List.copyOf(dependencies);
        requiredServices = List.copyOf(requiredServices);
        nodeContributions = List.copyOf(nodeContributions);
    }

    public record ApiVersionRange(String minimumInclusive, String maximumExclusive) {}

    public record PluginDependency(
            String pluginId, String minimumInclusive, String maximumExclusive) {}

    public record ServiceRequirement(String serviceId, String contractVersion) {}

    public record NodeContributionDescriptor(
            String contributionKey, String nodeType, List<NodeManifest.Entry> entries) {
        public NodeContributionDescriptor {
            entries = List.copyOf(entries);
        }
    }
}
