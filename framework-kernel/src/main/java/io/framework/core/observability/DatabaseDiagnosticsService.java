package io.framework.core.observability;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Read-only database health and schema diagnostics. No arbitrary SQL or row data is exposed. */
@Service
public class DatabaseDiagnosticsService {
    private static final Set<String> COUNT_TABLES =
            Set.of(
                    "fw_node",
                    "fw_node_type",
                    "fw_node_attr",
                    "fw_node_relation",
                    "fw_runtime_event",
                    "fw_auth_human_credential",
                    "fw_auth_human_session",
                    "fw_auth_client_credential",
                    "fw_authz_decision_event");

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;

    public DatabaseDiagnosticsService(DataSource dataSource, JdbcTemplate jdbc) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
    }

    public Diagnostics inspect() {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            String schema = connection.getSchema();
            OffsetDateTime serverTime =
                    jdbc.queryForObject(
                            "SELECT CURRENT_TIMESTAMP",
                            (rs, row) -> rs.getObject(1, OffsetDateTime.class));
            List<TableInfo> tables = readTables(metadata, connection.getCatalog(), schema);
            Set<String> tableNames =
                    tables.stream()
                            .map(TableInfo::name)
                            .collect(java.util.stream.Collectors.toSet());
            List<RowCount> counts = readCounts(tableNames);
            List<MigrationInfo> migrations = readMigrations();
            MigrationCounts migrationCounts = readMigrationCounts();
            long successful = migrationCounts.successful();
            long failed = migrationCounts.failed();
            String latestVersion =
                    migrations.stream()
                            .filter(MigrationInfo::success)
                            .map(MigrationInfo::version)
                            .filter(v -> v != null && !v.isBlank())
                            .findFirst()
                            .orElse(null);
            return new Diagnostics(
                    new ConnectionStatus(
                            true,
                            metadata.getDatabaseProductName(),
                            metadata.getDatabaseProductVersion(),
                            schema,
                            serverTime,
                            null),
                    new MigrationStatus(latestVersion, successful, failed, migrations),
                    tables,
                    counts);
        } catch (Exception exception) {
            return new Diagnostics(
                    new ConnectionStatus(
                            false, null, null, null, null, exception.getClass().getSimpleName()),
                    new MigrationStatus(null, 0, 0, List.of()),
                    List.of(),
                    List.of());
        }
    }

    private List<TableInfo> readTables(DatabaseMetaData metadata, String catalog, String schema)
            throws SQLException {
        List<TableInfo> result = new ArrayList<>();
        try (ResultSet rows = metadata.getTables(catalog, schema, null, new String[] {"TABLE"})) {
            while (rows.next() && result.size() < 200) {
                String tableName = rows.getString("TABLE_NAME");
                if (!tableName.startsWith("fw_")) continue;
                List<String> indexes = readIndexes(metadata, catalog, schema, tableName);
                result.add(new TableInfo(tableName, indexes));
            }
        }
        return List.copyOf(result);
    }

    private List<String> readIndexes(
            DatabaseMetaData metadata, String catalog, String schema, String tableName)
            throws SQLException {
        List<String> result = new ArrayList<>();
        try (ResultSet rows = metadata.getIndexInfo(catalog, schema, tableName, false, false)) {
            while (rows.next() && result.size() < 100) {
                String indexName = rows.getString("INDEX_NAME");
                if (indexName != null && !result.contains(indexName)) result.add(indexName);
            }
        }
        return List.copyOf(result);
    }

    private List<RowCount> readCounts(Set<String> tableNames) {
        return COUNT_TABLES.stream()
                .sorted()
                .filter(tableNames::contains)
                .map(tableName -> new RowCount(tableName, readCount(tableName)))
                .toList();
    }

    private long readCount(String tableName) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM " + tableName, Long.class);
        if (count == null)
            throw new IllegalStateException("COUNT returned no value for " + tableName);
        return count;
    }

    private MigrationCounts readMigrationCounts() {
        Boolean historyExists =
                jdbc.queryForObject(
                        "SELECT to_regclass('flyway_schema_history') IS NOT NULL", Boolean.class);
        if (!Boolean.TRUE.equals(historyExists)) return new MigrationCounts(0, 0);
        return jdbc.queryForObject(
                """
            SELECT COUNT(*) FILTER (WHERE success) AS successful_count,
                   COUNT(*) FILTER (WHERE NOT success) AS failed_count
            FROM flyway_schema_history
            """,
                (rs, row) ->
                        new MigrationCounts(
                                rs.getLong("successful_count"), rs.getLong("failed_count")));
    }

    private List<MigrationInfo> readMigrations() {
        Boolean historyExists =
                jdbc.queryForObject(
                        "SELECT to_regclass('flyway_schema_history') IS NOT NULL", Boolean.class);
        if (!Boolean.TRUE.equals(historyExists)) return List.of();
        return jdbc.query(
                """
            SELECT version, description, type, script, installed_on, success
            FROM flyway_schema_history
            ORDER BY installed_rank DESC
            LIMIT 50
            """,
                (rs, row) ->
                        new MigrationInfo(
                                rs.getString("version"),
                                rs.getString("description"),
                                rs.getString("type"),
                                rs.getString("script"),
                                rs.getObject("installed_on", LocalDateTime.class),
                                rs.getBoolean("success")));
    }

    private record MigrationCounts(long successful, long failed) {}

    public record Diagnostics(
            ConnectionStatus connection,
            MigrationStatus migrations,
            List<TableInfo> tables,
            List<RowCount> rowCounts) {
        public Diagnostics {
            tables = List.copyOf(tables);
            rowCounts = List.copyOf(rowCounts);
        }
    }

    public record ConnectionStatus(
            boolean connected,
            String databaseProduct,
            String databaseVersion,
            String schema,
            OffsetDateTime serverTime,
            String failureCode) {}

    public record MigrationStatus(
            String latestSuccessfulVersion,
            long successfulCount,
            long failedCount,
            List<MigrationInfo> recent) {
        public MigrationStatus {
            recent = List.copyOf(recent);
        }
    }

    public record MigrationInfo(
            String version,
            String description,
            String type,
            String script,
            LocalDateTime installedAt,
            boolean success) {}

    public record TableInfo(String name, List<String> indexes) {
        public TableInfo {
            indexes = List.copyOf(indexes);
        }
    }

    public record RowCount(String table, long count) {}
}
