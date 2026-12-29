package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.app.AppScope;
import io.framework.api.app.CallerApps;
import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.AuthRoleRelationStore;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.NodeTypeDtos;
import io.framework.core.node.NodeTypeService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.secret.SecretMaterialAccessConfiguration;
import io.framework.storage.internal.StorageObjectAccessConfiguration;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 存储插件从已打包 JAR 安装到 Host（本机 PostgreSQL）。 */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
class StorageHostInstallPostgresTest {
    private static final String PLUGIN_ID = "io.framework.storage";
    private static final String PLUGIN_VERSION = "0.1.0-SNAPSHOT";
    private static final String NAMESPACE = "APP." + PLUGIN_ID;
    private static final String DB = "framework_storage_host";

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
        registry.add(
                "framework.storage.blob-root",
                () -> System.getProperty("java.io.tmpdir") + "/framework-storage-host-test");
    }

    @TempDir Path directory;

    @Autowired PluginRuntimeCoordinator coordinator;
    @Autowired NodeTypeService nodeTypes;
    @Autowired NodeService nodes;
    @Autowired AuthRoleRelationStore roleRelations;
    @Autowired PluginServiceGrantService grants;
    @Autowired GateRegistry gate;
    @Autowired JdbcTemplate jdbc;
    @Autowired PluginSchemaMigrator schemaMigrator;
    @Autowired PlatformBootstrap bootstrap;
    @Autowired ObjectMapper mapper;

    private AuthenticatedContext administrator;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        PluginTestSchemas.migrate(schemaMigrator, PLUGIN_ID);
        try {
            coordinator.shutdown();
        } catch (RuntimeException ignored) {
        }
        jdbc.update("DELETE FROM fw_plugin_storage_object");
        jdbc.update(
                "DELETE FROM fw_plugin_storage_provider WHERE provider_id <> 'storage.local.default'");
        jdbc.update("DELETE FROM fw_plugin_service_grant WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("DELETE FROM fw_plugin_installation WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("DELETE FROM fw_plugin_node_binding WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update(
                """
            DELETE FROM fw_node WHERE owner_node_id=? AND type_id IN (
              SELECT id FROM fw_node_type WHERE namespace=? AND code IN ('OBJECT','PROVIDER')
            )
            """,
                PlatformBootstrap.PLATFORM_NODE_ID,
                NAMESPACE);
        jdbc.update(
                "DELETE FROM fw_node_type WHERE namespace=? AND code IN ('OBJECT','PROVIDER')",
                NAMESPACE);
        nodeTypes.create(
                new NodeTypeDtos.CreateRequest(
                        NAMESPACE,
                        "OBJECT",
                        "Storage Object",
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        null,
                        null,
                        null));
        nodeTypes.create(
                new NodeTypeDtos.CreateRequest(
                        NAMESPACE,
                        "PROVIDER",
                        "Storage Provider",
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        null,
                        null,
                        null));
        var pendingAdmin =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Storage host admin",
                                null));
        var admin = nodes.activatePending(pendingAdmin.id(), pendingAdmin.revision());
        roleRelations.createMembership(
                admin.id(), PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID, admin.id(), null);
        administrator = new AuthenticatedContext(null, null, admin.id(), Map.of());
    }

    @Test
    void installPublishesPutAndProviderList() throws Exception {
        Path releaseRoot = Files.createDirectory(directory.resolve("releases"));
        Path pluginJar = resolvePackagedPluginJar();
        Path staged = releaseRoot.resolve("framework-plugin-storage.jar");
        Files.copy(pluginJar, staged, StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(
                releaseRoot.resolve(staged.getFileName() + ".sha256"),
                sha256(staged),
                StandardCharsets.US_ASCII);

        var pipeline =
                new PluginArtifactPipeline(
                        directory.resolve("staging"), directory.resolve("artifact-store"), mapper);
        var releases = new FirstPartyPluginReleaseSource(releaseRoot, pipeline, "0.1.0-SNAPSHOT");
        var installed =
                coordinator.installFromRelease(PLUGIN_ID, PLUGIN_VERSION, releases, this::context);
        assertThat(installed.completed()).isTrue();

        grants.grant(
                PLUGIN_ID,
                SecretMaterialAccessConfiguration.SERVICE_ID,
                SecretMaterialAccessConfiguration.CONTRACT_VERSION,
                administrator);
        grants.grant(
                PLUGIN_ID,
                StorageObjectAccessConfiguration.SERVICE_ID,
                StorageObjectAccessConfiguration.CONTRACT_VERSION,
                administrator);

        assertThat(gate.find("storage.object.put")).isNotNull();
        assertThat(gate.find("storage.provider.list")).isNotNull();

        AppScope.enter(auth());
        try {
            var put =
                    gate.find("storage.object.put")
                            .handler()
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("objectId", "file.host.demo")
                                            .put("displayName", "demo.txt")
                                            .put("contentType", "text/plain")
                                            .put("ownerAppCode", "demo.app")
                                            .put(
                                                    "contentBase64",
                                                    Base64.getEncoder()
                                                            .encodeToString("hello".getBytes())),
                                    auth());
            assertThat(put.path("objectId").asText()).isEqualTo("file.host.demo");
            assertThat(put.path("providerId").asText()).isEqualTo("storage.local.demo.app");

            var providers =
                    gate.find("storage.provider.list")
                            .handler()
                            .handle(JsonNodeFactory.instance.objectNode(), auth());
            assertThat(providers.path("items")).isNotEmpty();
            assertThat(providers.path("items").get(0).path("ownerAppCode").asText())
                    .isEqualTo("demo.app");
        } finally {
            AppScope.clear();
        }
    }

    private PluginContext context(String pluginId, PluginManifest manifest) {
        return new PluginContext() {
            @Override
            public <T> T service(String serviceId, Class<T> serviceContract) {
                return null;
            }

            @Override
            public Map<String, String> configuration() {
                return Map.of();
            }
        };
    }

    private AuthenticatedContext auth() {
        return new AuthenticatedContext(
                null,
                null,
                null,
                Map.of(
                        CallerApps.ATTR_APP_NODE_ID,
                        UUID.fromString("00000000-0000-4000-8000-000000000111").toString(),
                        CallerApps.ATTR_APP_CODE,
                        "demo.app"));
    }

    private Path resolvePackagedPluginJar() {
        Path reactorJar =
                Path.of(
                                "..",
                                "framework-plugin-storage",
                                "target",
                                "framework-plugin-storage-0.1.0-SNAPSHOT.jar")
                        .toAbsolutePath()
                        .normalize();
        assertThat(reactorJar)
                .as("Storage plugin JAR must be packaged before Host install acceptance")
                .exists();
        return reactorJar;
    }

    private String sha256(Path path) throws Exception {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }
}
