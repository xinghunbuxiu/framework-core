package io.framework.testing;

import io.framework.core.plugin.LocalPostgresSupport;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Uses an isolated Docker PostgreSQL by default. The explicit framework.test.local-postgres
 * property selects a dedicated local test database, preserving the same SQL and concurrency tests.
 */
public final class PostgresTestDatabase implements BeforeAllCallback, AfterAllCallback {
    private final String databaseName;
    private final boolean local = Boolean.getBoolean("framework.test.local-postgres");
    private String localDatabaseName;
    private PostgreSQLContainer<?> container;

    public PostgresTestDatabase(String databaseName) {
        if (databaseName == null || !databaseName.matches("[a-z][a-z0-9_]{0,50}")) {
            throw new IllegalArgumentException("A dedicated test database name is required");
        }
        this.databaseName = databaseName;
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        if (local) {
            // Different suites may use the same logical name; keep their pools and rows separate.
            String suite =
                    Integer.toUnsignedString(
                            context.getRequiredTestClass().getName().hashCode(), 36);
            localDatabaseName =
                    "fwtest_"
                            + databaseName.substring(0, Math.min(45, databaseName.length()))
                            + "_"
                            + suite;
            LocalPostgresSupport.recreateDatabase(localDatabaseName);
        } else {
            container =
                    new PostgreSQLContainer<>("postgres:16-alpine")
                            .withDatabaseName(databaseName)
                            .withUsername("framework")
                            .withPassword("framework");
            container.start();
        }
    }

    @Override
    public void afterAll(ExtensionContext context) {
        if (container != null) {
            container.stop();
        }
    }

    public String getJdbcUrl() {
        return local ? LocalPostgresSupport.jdbcUrl(localDatabaseName) : container.getJdbcUrl();
    }

    public String getUsername() {
        return local ? LocalPostgresSupport.USER : container.getUsername();
    }

    public String getPassword() {
        return local ? LocalPostgresSupport.PASSWORD : container.getPassword();
    }
}
