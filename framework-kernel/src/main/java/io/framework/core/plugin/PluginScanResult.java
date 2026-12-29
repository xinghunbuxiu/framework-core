package io.framework.core.plugin;

import java.util.List;

public record PluginScanResult(List<PluginArtifact> plugins) {
    public PluginScanResult {
        plugins = List.copyOf(plugins);
    }
}
