package io.framework.core.plugin;

import io.framework.api.storage.StorageObjectAccess;
import io.framework.core.storage.StorageCodes;
import io.framework.core.storage.StorageObjectService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.node.PlatformBootstrap;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Host SPI tenancy: provider owner must match object owner (ADR-0161 follow-up).
 */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
class StorageObjectServiceTenancyPostgresTest {
    private static final String DB = "framework_storage_tenancy";

    @BeforeAll
    static void prepareDatabase() {
        LocalPostgresSupport.recreateDatabase(DB);
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> LocalPostgresSupport.jdbcUrl(DB));
        registry.add("spring.datasource.username", () -> LocalPostgresSupport.USER);
        registry.add("spring.datasource.password", () -> LocalPostgresSupport.PASSWORD);
        registry.add("framework.auth.service-token-signing-secret",
            () -> "test-only-signing-secret-at-least-32-bytes-long");
        registry.add("framework.auth.gate-audience-uri", () -> "https://framework.example.test/gate");
        registry.add("framework.storage.blob-root",
            () -> System.getProperty("java.io.tmpdir") + "/framework-storage-tenancy-test");
    }

    @Autowired StorageObjectService objects;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformBootstrap bootstrap;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        jdbc.update("DELETE FROM fw_plugin_storage_object");
        jdbc.update("DELETE FROM fw_plugin_storage_provider WHERE provider_id <> 'storage.local.default'");
    }

    @Test
    void putUsesPerAppDefaultAndRejectsForeignProvider() {
        StorageObjectAccess.Provider appA = objects.ensureDefaultLocalProvider("app.a");
        StorageObjectAccess.Provider appB = objects.ensureDefaultLocalProvider("app.b");
        assertThat(appA.providerId()).isEqualTo("storage.local.app.a");
        assertThat(appB.ownerAppCode()).isEqualTo("app.b");

        var meta = objects.put("obj.a", "a.txt", "text/plain", "app.a", null, null, "hello".getBytes());
        assertThat(meta.providerId()).isEqualTo("storage.local.app.a");
        assertThat(meta.ownerAppCode()).isEqualTo("app.a");

        assertThatThrownBy(() -> objects.put(
            "obj.stolen", "x.txt", "text/plain", "app.a", appB.providerId(), null, "x".getBytes()))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void blankProviderIdDoesNotFallBackToLegacyGlobalDefault() {
        objects.ensureDefaultLocalProvider("app.a");
        var meta = objects.put("obj.local", "a.txt", "text/plain", "app.a", "", null, "hi".getBytes());
        assertThat(meta.providerId()).isEqualTo("storage.local.app.a");
        assertThat(meta.providerId()).isNotEqualTo(StorageCodes.DEFAULT_LOCAL_PROVIDER_ID);
    }

    @Test
    void readAndDisableRejectForeignOwner() {
        objects.put("obj.a", "a.txt", "text/plain", "app.a", null, null, "hello".getBytes());
        assertThat(objects.findActive("obj.a", "app.b")).isEmpty();
        assertThatThrownBy(() -> objects.openMaterial("obj.a", "app.b", null))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
        assertThatThrownBy(() -> objects.disable("obj.a", 1L, "app.b", null))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
        byte[] bytes = objects.openMaterial("obj.a", "app.a", null);
        assertThat(bytes).isEqualTo("hello".getBytes());
    }

    @Test
    void listActiveRequiresOwnerAndScopes() {
        objects.put("obj.a", "a.txt", "text/plain", "app.a", null, null, "a".getBytes());
        objects.put("obj.b", "b.txt", "text/plain", "app.b", null, null, "b".getBytes());
        assertThat(objects.listActive("app.a")).extracting(StorageObjectAccess.ObjectMeta::objectId)
            .containsExactly("obj.a");
        assertThatThrownBy(() -> objects.listActive(" "))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void providerMutationsAndFindRequireOwner() {
        StorageObjectAccess.Provider appA = objects.ensureDefaultLocalProvider("app.a");
        StorageObjectAccess.Provider appB = objects.ensureDefaultLocalProvider("app.b");

        assertThat(objects.findActiveProvider(appA.providerId(), "app.a")).isPresent();
        assertThat(objects.findActiveProvider(appA.providerId(), "app.b")).isEmpty();

        assertThatThrownBy(() -> objects.updateProvider(
            appA.providerId(), "stolen", null, null, null, null, null, null, null, "app.b", 1L))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);

        assertThatThrownBy(() -> objects.disableProvider(appB.providerId(), 1L, "app.a"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);

        assertThatThrownBy(() -> objects.setDefaultProvider(appB.providerId(), 1L, "app.a"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
    }
}
