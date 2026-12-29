package io.framework.core.config;

import org.springframework.boot.autoconfigure.flyway.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Keeps deployed checksums intact while a fresh platform creates only platform tables. */
@Configuration(proxyBeanMethods = false)
public class CoreMigrationConfiguration {
    @Bean
    FlywayConfigurationCustomizer coreMigrationLocations(DataSource dataSource) {
        return configuration -> {
            try (Connection connection = dataSource.getConnection()) {
                String location = "classpath:db/core-migration";
                if (tableExists(connection, "fw_core_schema_lineage")) {
                    try (var statement = connection.prepareStatement("SELECT lineage FROM fw_core_schema_lineage");
                         ResultSet rows = statement.executeQuery()) {
                        if (!rows.next()) throw new IllegalStateException("Missing core schema lineage");
                        String lineage = rows.getString(1);
                        if ("legacy".equals(lineage)) location = "classpath:db/migration";
                        else if (!"core".equals(lineage)) throw new IllegalStateException("Unknown core schema lineage");
                        if (rows.next()) throw new IllegalStateException("Ambiguous core schema lineage");
                    }
                } else if (tableExists(connection, "flyway_schema_history")) {
                    location = "classpath:db/migration";
                }
                configuration.locations(location);
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot determine core schema lineage", failure);
            }
        };
    }

    private static boolean tableExists(Connection connection, String table) throws SQLException {
        try (ResultSet rows = connection.getMetaData().getTables(null, "public", table, new String[]{"TABLE"})) {
            while (rows.next()) {
                if (table.equals(rows.getString("TABLE_NAME"))) return true;
            }
            return false;
        }
    }
}
