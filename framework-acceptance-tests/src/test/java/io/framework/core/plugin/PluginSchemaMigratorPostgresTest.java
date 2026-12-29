package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
class PluginSchemaMigratorPostgresTest {
    private static final String DATABASE = "framework_plugin_migrations_test";
    @TempDir Path directory;
    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;
    private PluginSchemaMigrator migrator;

    @BeforeEach
    void prepare() {
        LocalPostgresSupport.recreateDatabase(DATABASE);
        dataSource =
                new DriverManagerDataSource(
                        LocalPostgresSupport.jdbcUrl(DATABASE),
                        LocalPostgresSupport.USER,
                        LocalPostgresSupport.PASSWORD);
        jdbc = new JdbcTemplate(dataSource);
        migrator = new PluginSchemaMigrator(dataSource, new ObjectMapper());
    }

    @Test
    void pluginSqlRollsBackOnFailureAndCanBeRetriedWithoutRepairingCore() throws Exception {
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/core-migration")
                .load()
                .migrate();
        String prefix = "META-INF/framework/db/company.orders/";
        try (var loader =
                jar(
                        "bad.jar",
                        Map.of(
                                prefix + "V1__orders.sql",
                                "CREATE TABLE company_orders(id UUID PRIMARY KEY); SELECT missing_column FROM company_orders;"))) {
            assertThatThrownBy(() -> migrator.migrate("company.orders", loader))
                    .isInstanceOf(RuntimeException.class);
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT to_regclass('public.company_orders') IS NULL",
                                Boolean.class))
                .isTrue();
        try (var loader =
                jar(
                        "good.jar",
                        Map.of(
                                prefix + "V1__orders.sql",
                                "CREATE TABLE company_orders(id UUID PRIMARY KEY);"))) {
            migrator.migrate("company.orders", loader);
            migrator.migrate("company.orders", loader);
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT to_regclass('public.company_orders') IS NOT NULL",
                                Boolean.class))
                .isTrue();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM "
                                        + PluginSchemaMigrator.historyTable("company.orders")
                                        + " WHERE version='1' AND success",
                                Integer.class))
                .isEqualTo(1);
    }

    @Test
    void legacyPluginSchemaIsAdoptedOnlyAfterCompleteHistoricalUpgrade() {
        Flyway legacy =
                Flyway.configure()
                        .dataSource(dataSource)
                        .locations("classpath:db/migration")
                        .load();
        legacy.migrate();
        for (String domain :
                java.util.List.of(
                        "ai",
                        "device",
                        "event",
                        "integration",
                        "messaging",
                        "organization",
                        "payment",
                        "reporting",
                        "scheduler",
                        "search",
                        "storage",
                        "workflow")) {
            String id = "io.framework." + domain;
            PluginTestSchemas.migrate(migrator, id);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM "
                                            + PluginSchemaMigrator.historyTable(id)
                                            + " WHERE type='BASELINE' AND version='1'",
                                    Integer.class))
                    .as(domain)
                    .isEqualTo(1);
        }
        assertThat(legacy.validateWithResult().validationSuccessful).isTrue();
    }

    @Test
    void refusesPartialAdoptionAndOversizedSqlBeforeExecutingAnything() throws Exception {
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/core-migration")
                .load()
                .migrate();
        jdbc.execute("CREATE TABLE fw_plugin_orders_one(id UUID)");
        String prefix = "META-INF/framework/db/company.orders/";
        try (var loader =
                jar(
                        "partial.jar",
                        Map.of(
                                prefix + "V1__orders.sql",
                                "SELECT 1;",
                                prefix + "legacy-adoption.json",
                                """
                {"minimumCoreVersion":"129","tables":["fw_plugin_orders_one","fw_plugin_orders_two"]}
                """))) {
            assertThatThrownBy(() -> migrator.migrate("company.orders", loader))
                    .isInstanceOf(PluginLoadException.class)
                    .hasMessageContaining("Partial legacy");
        }
        try (var loader =
                jar(
                        "large.jar",
                        Map.of(prefix + "V1__orders.sql", " ".repeat(4 * 1024 * 1024 + 1)))) {
            assertThatThrownBy(() -> migrator.migrate("company.orders", loader))
                    .isInstanceOf(PluginLoadException.class)
                    .hasMessageContaining("size limit");
        }
    }

    private URLClassLoader jar(String name, Map<String, String> entries) throws Exception {
        Path path = directory.resolve(name);
        try (var jar = new JarOutputStream(Files.newOutputStream(path))) {
            for (var entry : entries.entrySet()) {
                jar.putNextEntry(new JarEntry(entry.getKey()));
                jar.write(entry.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                jar.closeEntry();
            }
        }
        return new URLClassLoader(
                new java.net.URL[] {path.toUri().toURL()}, getClass().getClassLoader());
    }
}
