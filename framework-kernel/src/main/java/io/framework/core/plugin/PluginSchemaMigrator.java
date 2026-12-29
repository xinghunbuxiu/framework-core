package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.ResourceProvider;
import org.flywaydb.core.api.resource.LoadableResource;
import org.springframework.stereotype.Component;

/** Executes only bounded resources from the installed JAR, under a plugin-specific history. */
@Component
public final class PluginSchemaMigrator {
    private static final int MAX_SQL_BYTES = 4 * 1024 * 1024;
    private static final int MAX_TOTAL_BYTES = 32 * 1024 * 1024;
    private static final int MAX_SCRIPTS = 512;
    private static final int MAX_ADOPTION_BYTES = 64 * 1024;
    private final DataSource dataSource;
    private final ObjectMapper mapper;

    public PluginSchemaMigrator(DataSource dataSource, ObjectMapper mapper) {
        this.dataSource = dataSource;
        this.mapper = mapper;
    }

    public void migrate(String pluginId, ClassLoader loader) {
        if (!(loader instanceof URLClassLoader urls) || urls.getURLs().length != 1)
            throw new PluginLoadException("Plugin migrations require a single installed JAR");
        String prefix = "META-INF/framework/db/" + pluginId + "/";
        Map<String, LoadableResource> resources = new LinkedHashMap<>();
        LegacyAdoption adoption = null;
        try (JarFile jar = new JarFile(Path.of(urls.getURLs()[0].toURI()).toFile(), false)) {
            int total = 0;
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.startsWith(prefix)) continue;
                String relative = name.substring(prefix.length());
                if (relative.contains("/"))
                    throw new PluginLoadException("Nested plugin migration paths are not allowed");
                boolean metadata = relative.equals("legacy-adoption.json");
                if (!metadata && !relative.endsWith(".sql")) continue;
                int limit = metadata ? MAX_ADOPTION_BYTES : MAX_SQL_BYTES;
                byte[] bytes;
                try (var input = jar.getInputStream(entry)) {
                    bytes = input.readNBytes(limit + 1);
                }
                if (bytes.length > limit || (total += bytes.length) > MAX_TOTAL_BYTES)
                    throw new PluginLoadException("Plugin migration resources exceed size limit");
                if (metadata) adoption = mapper.readValue(bytes, LegacyAdoption.class);
                else if (resources.putIfAbsent(
                                relative,
                                new SqlResource(
                                        name, relative, new String(bytes, StandardCharsets.UTF_8)))
                        != null) throw new PluginLoadException("Duplicate plugin migration");
                if (resources.size() > MAX_SCRIPTS)
                    throw new PluginLoadException("Too many plugin migrations");
            }
        } catch (IOException | java.net.URISyntaxException failure) {
            throw new PluginLoadException("Cannot read plugin migrations", failure);
        }
        if (resources.isEmpty()) return;
        String history = historyTable(pluginId);
        boolean adopt = canAdopt(history, adoption);
        Flyway.configure(PluginSchemaMigrator.class.getClassLoader())
                .dataSource(dataSource)
                .defaultSchema("public")
                .schemas("public")
                .table(history)
                .locations("classpath:" + prefix)
                .resourceProvider(new BundledResources(resources))
                .baselineOnMigrate(true)
                .baselineVersion(adopt ? "1" : "0")
                .validateMigrationNaming(true)
                .cleanDisabled(true)
                .placeholderReplacement(false)
                .load()
                .migrate();
    }

    private boolean canAdopt(String history, LegacyAdoption adoption) {
        if (adoption == null || adoption.tables() == null || adoption.tables().isEmpty())
            return false;
        try (Connection connection = dataSource.getConnection()) {
            if (exists(connection, history)) return false;
            int present = 0;
            for (String table : adoption.tables()) {
                if (table == null || !table.matches("fw_[a-z][a-z0-9_]+"))
                    throw new PluginLoadException("Invalid legacy adoption table");
                if (exists(connection, table)) present++;
            }
            if (present == 0) return false;
            if (present != adoption.tables().size())
                throw new PluginLoadException(
                        "Partial legacy plugin schema; explicit repair is required");
            if (!exists(connection, "flyway_schema_history"))
                throw new PluginLoadException("Legacy plugin schema has no core migration history");
            try (var statement =
                    connection.prepareStatement(
                            "SELECT 1 FROM flyway_schema_history WHERE version = ? AND success = true")) {
                statement.setString(1, adoption.minimumCoreVersion());
                try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next())
                        throw new PluginLoadException(
                                "Legacy schema must be upgraded before plugin adoption");
                }
            }
            return true;
        } catch (SQLException failure) {
            throw new PluginLoadException("Cannot validate legacy plugin schema", failure);
        }
    }

    private static boolean exists(Connection connection, String table) throws SQLException {
        try (var statement =
                connection.prepareStatement(
                        "SELECT 1 FROM information_schema.tables WHERE table_schema = 'public' AND table_name = ?")) {
            statement.setString(1, table);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next();
            }
        }
    }

    static String historyTable(String pluginId) {
        try {
            byte[] hash =
                    MessageDigest.getInstance("SHA-256")
                            .digest(pluginId.getBytes(StandardCharsets.UTF_8));
            return "fw_migration_" + HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private record LegacyAdoption(String minimumCoreVersion, List<String> tables) {}

    private record BundledResources(Map<String, LoadableResource> resources)
            implements ResourceProvider {
        private BundledResources {
            resources = Map.copyOf(resources);
        }

        @Override
        public LoadableResource getResource(String name) {
            return resources.get(name);
        }

        @Override
        public Collection<LoadableResource> getResources(String prefix, String[] suffixes) {
            return resources.values().stream()
                    .filter(
                            resource ->
                                    resource.getFilename().startsWith(prefix)
                                            && Arrays.stream(suffixes)
                                                    .anyMatch(resource.getFilename()::endsWith))
                    .toList();
        }
    }

    private static final class SqlResource extends LoadableResource {
        private final String path;
        private final String name;
        private final String sql;

        private SqlResource(String path, String name, String sql) {
            this.path = path;
            this.name = name;
            this.sql = sql;
        }

        @Override
        public Reader read() {
            return new StringReader(sql);
        }

        @Override
        public String getAbsolutePath() {
            return path;
        }

        @Override
        public String getAbsolutePathOnDisk() {
            return null;
        }

        @Override
        public String getFilename() {
            return name;
        }

        @Override
        public String getRelativePath() {
            return name;
        }
    }
}
