package io.framework.core.plugin;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

/** 在无 Docker / Testcontainers 时用本机 PostgreSQL 做 Host 安装冒烟。 */
public final class LocalPostgresSupport {
    public static final String HOST =
            System.getenv().getOrDefault("FRAMEWORK_TEST_PG_HOST", "localhost");
    public static final String PORT =
            System.getenv().getOrDefault("FRAMEWORK_TEST_PG_PORT", "5432");
    public static final String USER =
            System.getenv().getOrDefault("FRAMEWORK_TEST_PG_USER", "framework");
    public static final String PASSWORD =
            System.getenv().getOrDefault("FRAMEWORK_TEST_PG_PASSWORD", "framework");

    private LocalPostgresSupport() {}

    public static boolean available() {
        try (Connection connection =
                DriverManager.getConnection(
                        "jdbc:postgresql://" + HOST + ":" + PORT + "/postgres", USER, PASSWORD)) {
            return connection.isValid(2);
        } catch (Exception exception) {
            return false;
        }
    }

    public static void recreateDatabase(String databaseName) {
        try (Connection connection =
                        DriverManager.getConnection(
                                "jdbc:postgresql://" + HOST + ":" + PORT + "/postgres",
                                USER,
                                PASSWORD);
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(true);
            statement.execute(
                    "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '"
                            + databaseName
                            + "' AND pid <> pg_backend_pid()");
            statement.execute("DROP DATABASE IF EXISTS " + databaseName);
            statement.execute("CREATE DATABASE " + databaseName + " OWNER " + USER);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Cannot prepare local database " + databaseName, exception);
        }
    }

    public static String jdbcUrl(String databaseName) {
        return "jdbc:postgresql://" + HOST + ":" + PORT + "/" + databaseName;
    }
}
