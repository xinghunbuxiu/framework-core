package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.node.PlatformBootstrap;
import io.framework.integration.internal.IntegrationConnectionService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

/** ADR-0164: connectionId / webhook eventId / sync jobId are APP-local. */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@org.springframework.context.annotation.Import({
    IntegrationConnectionService.class,
    io.framework.integration.internal.IntegrationConnectionStore.class,
    io.framework.integration.internal.IntegrationWebhookService.class,
    io.framework.integration.internal.IntegrationSyncJobService.class,
    io.framework.integration.internal.IntegrationSyncTemplateService.class
})
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
class IntegrationConnectionServiceTenancyPostgresTest {
    private static final String DB = "framework_integration_tenancy";

    @BeforeAll
    static void prepareDatabase() {
        LocalPostgresSupport.recreateDatabase(DB);
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> LocalPostgresSupport.jdbcUrl(DB));
        registry.add("spring.datasource.username", () -> LocalPostgresSupport.USER);
        registry.add("spring.datasource.password", () -> LocalPostgresSupport.PASSWORD);
        registry.add(
                "framework.auth.service-token-signing-secret",
                () -> "test-only-signing-secret-at-least-32-bytes-long");
        registry.add(
                "framework.auth.gate-audience-uri", () -> "https://framework.example.test/gate");
    }

    @Autowired IntegrationConnectionService connections;
    @Autowired JdbcTemplate jdbc;
    @Autowired PluginSchemaMigrator schemaMigrator;
    @Autowired PlatformBootstrap bootstrap;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        PluginTestSchemas.migrate(schemaMigrator, "io.framework.integration");
        jdbc.update("DELETE FROM fw_plugin_integration_sync_mapping");
        jdbc.update("DELETE FROM fw_plugin_integration_sync_resource");
        jdbc.update("DELETE FROM fw_plugin_integration_sync_job");
        jdbc.update("DELETE FROM fw_plugin_integration_webhook_event");
        jdbc.update("DELETE FROM fw_plugin_integration_connection");
    }

    @Test
    void createAllowsSameConnectionIdAcrossApps() {
        connections.create("shared.http", "http.rest", "A", "secret:a", "app.a", "{}");
        IntegrationConnectionAccess.Connection b =
                connections.create("shared.http", "http.rest", "B", "secret:b", "app.b", "{}");
        assertThat(b.ownerAppCode()).isEqualTo("app.b");
        assertThat(connections.findActive("shared.http", "app.a")).isPresent();
        assertThat(connections.findActive("shared.http", "app.b")).isPresent();
        assertThat(connections.findActive("shared.http")).isEmpty();
    }

    @Test
    void sameAppDuplicateConnectionIdConflicts() {
        connections.create("dup.http", "http.rest", "A", "secret:a", "app.a", "{}");
        assertThatThrownBy(
                        () ->
                                connections.create(
                                        "dup.http",
                                        "http.rest",
                                        "Again",
                                        "secret:a2",
                                        "app.a",
                                        "{}"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void mutateAndLookupOnlyTouchesOwningRowWhenIdsCollide() {
        connections.create("shared.http", "http.rest", "A", "secret:a", "app.a", "{}");
        connections.create("shared.http", "http.rest", "B", "secret:b", "app.b", "{}");

        connections.update("shared.http", "B-updated", "secret:x", "{}", 1L, "app.b");
        assertThat(connections.findActive("shared.http", "app.a").orElseThrow().displayName())
                .isEqualTo("A");
        assertThat(connections.findActive("shared.http", "app.b").orElseThrow().displayName())
                .isEqualTo("B-updated");

        connections.delete("shared.http", 1L, "app.a");
        assertThat(connections.findActive("shared.http", "app.a")).isEmpty();
        assertThat(connections.findActive("shared.http", "app.b")).isPresent();
    }

    @Test
    void webhookAndSyncIdsAreAppLocal() {
        connections.create("shared.http", "http.rest", "A", "secret:a", "app.a", "{}");
        connections.create("shared.http", "http.rest", "B", "secret:b", "app.b", "{}");

        connections.appendAcceptedWebhook("evt.shared", "shared.http", "app.a", "{\"n\":1}");
        connections.appendAcceptedWebhook("evt.shared", "shared.http", "app.b", "{\"n\":2}");
        assertThat(connections.findWebhook("evt.shared", "app.a")).isPresent();
        assertThat(connections.findWebhook("evt.shared", "app.b")).isPresent();

        connections.appendAcceptedSyncJob(
                "job.shared",
                "shared.http",
                "app.a",
                IntegrationConnectionAccess.SYNC_DIRECTION_INBOUND,
                "order",
                "{}");
        connections.appendAcceptedSyncJob(
                "job.shared",
                "shared.http",
                "app.b",
                IntegrationConnectionAccess.SYNC_DIRECTION_INBOUND,
                "order",
                "{}");
        assertThat(connections.findSyncJob("job.shared", "app.a")).isPresent();
        assertThat(connections.findSyncJob("job.shared", "app.b")).isPresent();
    }

    @Test
    void foreignOwnerMutateIsNotFoundNotConflict() {
        connections.create("only.a", "http.rest", "A", "secret:a", "app.a", "{}");
        assertThatThrownBy(() -> connections.delete("only.a", 99L, "app.b"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThatThrownBy(() -> connections.delete("missing.http", 99L, "app.b"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }
}
