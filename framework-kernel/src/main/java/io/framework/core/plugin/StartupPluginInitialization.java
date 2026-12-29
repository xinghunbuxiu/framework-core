package io.framework.core.plugin;

import io.framework.api.plugin.StartupPluginDefinition;
import io.framework.api.plugin.StartupPluginReadiness;
import java.io.IOException;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.stereotype.Component;

/**
 * Initializes declared startup plugins after Core migrations, before their runtime beans are
 * created.
 */
@Component
@DependsOnDatabaseInitialization
public final class StartupPluginInitialization implements InitializingBean, StartupPluginReadiness {
    private final List<StartupPluginDefinition> definitions;
    private final PluginSchemaMigrator migrations;
    private final Set<String> initialized = new HashSet<>();

    public StartupPluginInitialization(
            List<StartupPluginDefinition> definitions, PluginSchemaMigrator migrations) {
        this.definitions = List.copyOf(definitions);
        this.migrations = migrations;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        Set<String> declared = new HashSet<>();
        for (var definition : definitions) {
            if (!declared.add(definition.pluginId()))
                throw new IllegalStateException("Duplicate startup plugin identity");
            var source = definition.resourceOwner().getProtectionDomain().getCodeSource();
            if (source == null)
                throw new IllegalStateException("Startup plugin has no owned code source");
            Path path = Path.of(source.getLocation().toURI());
            if (Files.isSymbolicLink(path))
                throw new IllegalStateException(
                        "Startup plugin source must not be a symbolic link");
            Path temporary = null;
            try {
                if (Files.isDirectory(path)) {
                    temporary = bundleDevelopmentMigrations(path, definition.pluginId());
                    path = temporary;
                }
                try (var loader =
                        new URLClassLoader(new java.net.URL[] {path.toUri().toURL()}, null)) {
                    migrations.migrate(definition.pluginId(), loader);
                }
                initialized.add(definition.pluginId());
            } finally {
                if (temporary != null) Files.deleteIfExists(temporary);
            }
        }
    }

    @Override
    public void requireInitialized(String pluginId) {
        if (!initialized.contains(pluginId))
            throw new IllegalStateException(
                    "Startup plugin schema is not initialized: " + pluginId);
    }

    /**
     * Maven/IDE classes directories use the same bounded JAR migration path as deployment
     * artifacts.
     */
    private Path bundleDevelopmentMigrations(Path source, String pluginId) throws IOException {
        String prefix = "META-INF/framework/db/" + pluginId + "/";
        Path directory = source.resolve(prefix);
        Path output = Files.createTempFile("framework-startup-migrations-", ".jar");
        try (var jar = new JarOutputStream(Files.newOutputStream(output))) {
            if (Files.exists(directory)) {
                if (!directory.toRealPath().startsWith(source.toRealPath()))
                    throw new IOException("Migration directory escapes owned source");
                try (var files = Files.list(directory)) {
                    long total = 0;
                    int count = 0;
                    var entries = files.iterator();
                    while (entries.hasNext()) {
                        if (++count > 512)
                            throw new IOException("Too many startup migration resources");
                        Path file = entries.next();
                        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file))
                            throw new IOException("Migration entries must be regular owned files");
                        byte[] bytes;
                        try (var input = Files.newInputStream(file)) {
                            bytes = input.readNBytes(4 * 1024 * 1024 + 1);
                        }
                        if (bytes.length > 4 * 1024 * 1024
                                || (total += bytes.length) > 32 * 1024 * 1024)
                            throw new IOException(
                                    "Startup plugin migration resources exceed limit");
                        jar.putNextEntry(new JarEntry(prefix + file.getFileName()));
                        jar.write(bytes);
                        jar.closeEntry();
                    }
                }
            }
            return output;
        } catch (IOException | RuntimeException failure) {
            try {
                Files.deleteIfExists(output);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }
}
