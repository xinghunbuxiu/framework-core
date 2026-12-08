package io.framework.core.plugin;

import io.framework.api.plugin.PluginManifest;
import java.nio.file.Path;

public record PluginArtifact(
    Path path,
    String sha256,
    PluginManifest manifest,
    String providerClass
) {}
