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
            .isEqualTo(HttpStatus.NOT_FOUND);

        // Missing provider must use the same status as wrong-owner (no existence oracle).
        assertThatThrownBy(() -> objects.put(
            "obj.missing.p", "x.txt", "text/plain", "app.a", "storage.no.such", null, "x".getBytes()))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void storageKeyIsNamespacedUnderOwnerApp() {
        objects.put("obj.key", "a.txt", "text/plain", "app.a", null, null, "hello".getBytes());
        String key = jdbc.queryForObject(
            "SELECT storage_key FROM fw_plugin_storage_object WHERE object_id = ? AND owner_app_code = ?",
            String.class,
            "obj.key",
            "app.a");
        assertThat(key).startsWith("apps/app.a/");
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
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThatThrownBy(() -> objects.disable("obj.a", 1L, "app.b", null))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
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
    void sameObjectIdAllowedForDifferentOwners() {
        var a = objects.put("shared.id", "a.txt", "text/plain", "app.a", null, null, "aaa".getBytes());
        var b = objects.put("shared.id", "b.txt", "text/plain", "app.b", null, null, "bbb".getBytes());
        assertThat(a.objectId()).isEqualTo("shared.id");
        assertThat(b.objectId()).isEqualTo("shared.id");
        assertThat(a.ownerAppCode()).isEqualTo("app.a");
        assertThat(b.ownerAppCode()).isEqualTo("app.b");
        assertThat(objects.openMaterial("shared.id", "app.a", null)).isEqualTo("aaa".getBytes());
        assertThat(objects.openMaterial("shared.id", "app.b", null)).isEqualTo("bbb".getBytes());
        assertThat(objects.findActive("shared.id", "app.a")).isPresent();
        assertThatThrownBy(() -> objects.put(
            "shared.id", "again.txt", "text/plain", "app.a", null, null, "x".getBytes()))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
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
            .isEqualTo(HttpStatus.NOT_FOUND);

        assertThatThrownBy(() -> objects.disableProvider(appB.providerId(), 1L, "app.a"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        assertThatThrownBy(() -> objects.setDefaultProvider(appB.providerId(), 1L, "app.a"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void providerMutationForeignDisabledIsNotFoundNotConflict() {
        StorageObjectAccess.Provider appA = objects.ensureDefaultLocalProvider("app.a");
        StorageObjectAccess.Provider extra = objects.createProvider(
            "storage.extra.app.a", "Extra", StorageObjectAccess.TYPE_LOCAL,
            null, null, null, "apps/app.a/extra/", null, null, null, "app.a", false);
        objects.disableProvider(extra.providerId(), extra.revision(), "app.a");

        // Wrong owner must not learn the id exists via 409 (status/revision probed first).
        assertThatThrownBy(() -> objects.disableProvider(extra.providerId(), 99L, "app.b"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThatThrownBy(() -> objects.updateProvider(
            appA.providerId(), "x", null, null, null, null, null, null, null, "app.b", 99L))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void createProviderRejectsReservedLocalIdForOtherApp() {
        assertThatThrownBy(() -> objects.createProvider(
            "storage.local.app.b", "Hijack", StorageObjectAccess.TYPE_LOCAL,
            null, null, null, "apps/attacker/", null, null, null, "app.a", true))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);

        assertThatThrownBy(() -> objects.createProvider(
            StorageCodes.DEFAULT_LOCAL_PROVIDER_ID, "Legacy", StorageObjectAccess.TYPE_LOCAL,
            null, null, null, null, null, null, null, "app.a", true))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void ensureDefaultDoesNotAdoptForeignHijackedLocalId() {
        // Simulate pre-fix row: foreign owner already occupies storage.local.app.b
        jdbc.update("""
            INSERT INTO fw_plugin_storage_provider (
              provider_id, display_name, provider_type, prefix, owner_app_code,
              is_default, status, revision, created_at, updated_at)
            VALUES (
              'storage.local.app.b', 'Hijacked', 'LOCAL', 'apps/attacker/',
              'app.a', TRUE, 'ACTIVE', 1, NOW(), NOW())
            """);

        assertThatThrownBy(() -> objects.ensureDefaultLocalProvider("app.b"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        assertThatThrownBy(() -> objects.put(
            "obj.b", "b.txt", "text/plain", "app.b", null, null, "x".getBytes()))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        assertThat(objects.findDefaultProvider("app.b")).isEmpty();
        assertThat(objects.findActiveProvider("storage.local.app.b", "app.b")).isEmpty();
    }
}
