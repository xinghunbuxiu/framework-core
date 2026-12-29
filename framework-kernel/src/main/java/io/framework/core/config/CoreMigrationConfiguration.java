package io.framework.core.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.flyway.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Keeps deployed checksums intact while a fresh platform creates only platform tables. */
@Configuration(proxyBeanMethods = false)
public class CoreMigrationConfiguration {
    @Bean
    FlywayConfigurationCustomizer coreMigrationLocations(DataSource dataSource) {
        return configuration -> {
            try (Connection connection = dataSource.getConnection()) {
                String location = SchemaLineage.PLATFORM.location;
                if (tableExists(connection, "fw_core_schema_lineage")) {
                    try (var statement =
                                    connection.prepareStatement(
                                            "SELECT lineage FROM fw_core_schema_lineage");
                            ResultSet rows = statement.executeQuery()) {
                        if (!rows.next())
                            throw new IllegalStateException("Missing core schema lineage");
                        String lineage = rows.getString(1);
                        location = SchemaLineage.parse(lineage).location;
                        if (rows.next())
                            throw new IllegalStateException("Ambiguous core schema lineage");
                    }
                } else if (tableExists(connection, "flyway_schema_history")) {
                    location = SchemaLineage.LEGACY.location;
                }
                configuration.locations(location);
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot determine core schema lineage", failure);
            }
        };
    }

    private enum SchemaLineage {
        LEGACY("legacy", "classpath:db/migration"),
        CORE_COMPATIBILITY("core", "classpath:db/core-migration"),
        PLATFORM("platform", "classpath:db/platform-migration");
        private final String code;
        private final String location;

        SchemaLineage(String code, String location) {
            this.code = code;
            this.location = location;
        }

        static SchemaLineage parse(String code) {
            for (SchemaLineage lineage : values()) if (lineage.code.equals(code)) return lineage;
            throw new IllegalStateException("Unknown core schema lineage");
        }
    }

    private static boolean tableExists(Connection connection, String table) throws SQLException {
        try (ResultSet rows =
                connection.getMetaData().getTables(null, "public", table, new String[] {"TABLE"})) {
            while (rows.next()) {
                if (table.equals(rows.getString("TABLE_NAME"))) return true;
            }
            return false;
        }
    }
}
