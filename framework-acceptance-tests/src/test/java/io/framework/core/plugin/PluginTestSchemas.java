package io.framework.core.plugin;

import java.net.URLClassLoader;
import java.nio.file.Path;

/** Legacy service-focused fixtures initialize only their own plugin's packaged schema. */
final class PluginTestSchemas {
    private PluginTestSchemas() {}

    static void migrate(PluginSchemaMigrator migrator, String pluginId) {
        String artifact = "framework-plugin-" + pluginId.substring(pluginId.lastIndexOf('.') + 1);
        Path jar = Path.of("..", artifact, "target", artifact + "-0.1.0-SNAPSHOT.jar");
        try (URLClassLoader loader =
                new URLClassLoader(
                        new java.net.URL[] {jar.toUri().toURL()},
                        PluginTestSchemas.class.getClassLoader())) {
            migrator.migrate(pluginId, loader);
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
