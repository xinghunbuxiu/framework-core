package io.framework.core.plugin;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

/**
 * 在无 Docker / Testcontainers 时用本机 PostgreSQL 做 Host 安装冒烟。
 */
final class LocalPostgresSupport {
    static final String HOST = System.getenv().getOrDefault("FRAMEWORK_TEST_PG_HOST", "localhost");
    static final String PORT = System.getenv().getOrDefault("FRAMEWORK_TEST_PG_PORT", "5432");
    static final String USER = System.getenv().getOrDefault("FRAMEWORK_TEST_PG_USER", "framework");
    static final String PASSWORD = System.getenv().getOrDefault("FRAMEWORK_TEST_PG_PASSWORD", "framework");

    private LocalPostgresSupport() {}

    static boolean available() {
        try (Connection connection = DriverManager.getConnection(
            "jdbc:postgresql://" + HOST + ":" + PORT + "/postgres", USER, PASSWORD)) {
            return connection.isValid(2);
        } catch (Exception exception) {
            return false;
        }
    }

    static void recreateDatabase(String databaseName) {
        try (Connection connection = DriverManager.getConnection(
            "jdbc:postgresql://" + HOST + ":" + PORT + "/postgres", USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            connection.setAutoCommit(true);
            statement.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '"
                + databaseName + "' AND pid <> pg_backend_pid()");
            statement.execute("DROP DATABASE IF EXISTS " + databaseName);
            statement.execute("CREATE DATABASE " + databaseName + " OWNER " + USER);
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot prepare local database " + databaseName, exception);
        }
    }

    static String jdbcUrl(String databaseName) {
        return "jdbc:postgresql://" + HOST + ":" + PORT + "/" + databaseName;
    }
}
