package io.framework.core.plugin;

import io.framework.api.plugin.PluginManifest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 从可信 catalog 展开选择性部署所需的插件闭包（ADR-0071 / REL-01）。 仅处理 {@code plugin.json} 声明的 JAR 依赖；Host SPI
 * 组合不在此展开。
 */
public final class SelectiveReleasePlanner {

    public Plan plan(Collection<PluginArtifact> catalog, Collection<String> selectedPluginIds) {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(selectedPluginIds, "selectedPluginIds");

        Map<String, PluginArtifact> byId = indexCatalog(catalog);
        Set<String> required = new LinkedHashSet<>();
        for (String pluginId : selectedPluginIds) {
            if (pluginId == null || pluginId.isBlank())
                throw new IllegalArgumentException("selected pluginId must be non-blank");
            String id = pluginId.trim();
            if (!byId.containsKey(id))
                throw new PluginScanException("Selected plugin is not in the catalog: " + id);
            collectTransitive(id, byId, required, new LinkedHashSet<>());
        }

        List<PluginArtifact> ordered = new ArrayList<>();
        Set<String> visited = new LinkedHashSet<>();
        Set<String> visiting = new LinkedHashSet<>();
        for (String pluginId : required) visit(pluginId, byId, visited, visiting, ordered);
        return new Plan(List.copyOf(ordered));
    }

    private static Map<String, PluginArtifact> indexCatalog(Collection<PluginArtifact> catalog) {
        Map<String, PluginArtifact> byId = new LinkedHashMap<>();
        for (PluginArtifact artifact : catalog) {
            if (artifact == null || artifact.manifest() == null)
                throw new IllegalArgumentException("catalog entries must be non-null");
            String pluginId = artifact.manifest().pluginId();
            PluginArtifact previous = byId.put(pluginId, artifact);
            if (previous != null)
                throw new PluginScanException("Catalog contains duplicate pluginId: " + pluginId);
        }
        return byId;
    }

    private static void collectTransitive(
            String pluginId,
            Map<String, PluginArtifact> byId,
            Set<String> required,
            Set<String> stack) {
        if (!required.add(pluginId)) return;
        if (!stack.add(pluginId))
            throw new PluginScanException(
                    "Plugin dependency cycle: " + String.join(" -> ", stack) + " -> " + pluginId);
        PluginArtifact artifact = byId.get(pluginId);
        if (artifact == null)
            throw new PluginScanException("Missing plugin dependency in catalog: " + pluginId);
        for (PluginManifest.PluginDependency dependency : artifact.manifest().dependencies()) {
            PluginArtifact target = byId.get(dependency.pluginId());
            if (target == null)
                throw new PluginScanException(
                        "Missing plugin dependency "
                                + dependency.pluginId()
                                + " required by "
                                + pluginId);
            SemanticVersion version = SemanticVersion.parse(target.manifest().pluginVersion());
            SemanticVersion minimum = SemanticVersion.parse(dependency.minimumInclusive());
            SemanticVersion maximum = SemanticVersion.parse(dependency.maximumExclusive());
            if (version.compareTo(minimum) < 0 || version.compareTo(maximum) >= 0)
                throw new PluginScanException(
                        "Plugin dependency version is incompatible: "
                                + dependency.pluginId()
                                + " required by "
                                + pluginId);
            collectTransitive(dependency.pluginId(), byId, required, stack);
        }
        stack.remove(pluginId);
    }

    private static void visit(
            String pluginId,
            Map<String, PluginArtifact> byId,
            Set<String> visited,
            Set<String> visiting,
            List<PluginArtifact> ordered) {
        if (visited.contains(pluginId)) return;
        if (!visiting.add(pluginId))
            throw new PluginScanException(
                    "Plugin dependency cycle: "
                            + String.join(" -> ", visiting)
                            + " -> "
                            + pluginId);
        PluginArtifact plugin = byId.get(pluginId);
        for (PluginManifest.PluginDependency dependency : plugin.manifest().dependencies())
            visit(dependency.pluginId(), byId, visited, visiting, ordered);
        visiting.remove(pluginId);
        visited.add(pluginId);
        ordered.add(plugin);
    }

    public record Plan(List<PluginArtifact> artifacts) {
        public Plan {
            artifacts = List.copyOf(Objects.requireNonNull(artifacts, "artifacts"));
        }

        public List<String> pluginIds() {
            return artifacts.stream().map(a -> a.manifest().pluginId()).toList();
        }
    }
}
