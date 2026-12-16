package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.NodeTypeDtos;
import io.framework.core.node.NodeTypeService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.integration.IntegrationCenterPluginProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies Integration Center installs as a first-party plugin and contributes a Host Node
 * whose Gate actions are callable after install — not via the plugin JAR directly.
 */
@Testcontainers
@SpringBootTest(classes = FrameworkCoreApplication.class)
class IntegrationCenterHostInstallPostgresTest {
    private static final String PLUGIN_ID = IntegrationCenterPluginProvider.PLUGIN_ID;
    private static final String NAMESPACE = "APP." + PLUGIN_ID;

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("framework_integration_host")
        .withUsername("framework").withPassword("framework");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("framework.auth.service-token-signing-secret",
            () -> "test-only-signing-secret-at-least-32-bytes-long");
        registry.add("framework.auth.gate-audience-uri", () -> "https://framework.example.test/gate");
    }

    @TempDir Path directory;

    @Autowired PluginRuntimeCoordinator coordinator;
    @Autowired PluginInstallationService installations;
    @Autowired NodeTypeService nodeTypes;
    @Autowired GateRegistry gate;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformBootstrap bootstrap;
    @Autowired ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        try {
            coordinator.shutdown();
        } catch (RuntimeException ignored) {
        }
        jdbc.update("DELETE FROM fw_plugin_installation WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("DELETE FROM fw_plugin_node_binding WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("""
            DELETE FROM fw_node WHERE owner_node_id=? AND type_id IN (
              SELECT id FROM fw_node_type WHERE namespace=? AND code='CONNECTOR'
            )
            """, PlatformBootstrap.PLATFORM_NODE_ID, NAMESPACE);
        jdbc.update("DELETE FROM fw_node_type WHERE namespace=? AND code='CONNECTOR'", NAMESPACE);
        nodeTypes.create(new NodeTypeDtos.CreateRequest(
            NAMESPACE, "CONNECTOR", "Integration Connector Catalog",
            PlatformBootstrap.PLATFORM_NODE_ID, null, null, null, null, null));
    }

    @Test
    void installPublishesConnectorNodeActionsOnTheHostGate() throws Exception {
        Path releaseRoot = Files.createDirectory(directory.resolve("releases"));
        Path pluginJar = resolvePackagedPluginJar();
        Path staged = releaseRoot.resolve("framework-plugin-integration.jar");
        Files.copy(pluginJar, staged, StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(releaseRoot.resolve(staged.getFileName() + ".sha256"),
            sha256(staged), StandardCharsets.US_ASCII);

        var pipeline = new PluginArtifactPipeline(directory.resolve("staging"),
            directory.resolve("artifact-store"), mapper);
        var releases = new FirstPartyPluginReleaseSource(releaseRoot, pipeline, "0.1.0-SNAPSHOT");

        var installed = coordinator.installFromRelease(PLUGIN_ID, "0.1.0-SNAPSHOT", releases, this::context);
        assertThat(installed.completed()).isTrue();
        assertThat(installed.status()).isEqualTo("ACTIVE");
        assertThat(installations.findRequired(PLUGIN_ID).pluginId()).isEqualTo(PLUGIN_ID);

        var listEntry = gate.find(IntegrationCenterPluginProvider.ACTION_LIST);
        assertThat(listEntry).isNotNull();
        assertThat(listEntry.nodeType()).isEqualTo(IntegrationCenterPluginProvider.NODE_TYPE);

        var listed = listEntry.handler().handle(JsonNodeFactory.instance.objectNode(), auth());
        assertThat(listed.path("items")).hasSize(1);
        assertThat(listed.path("items").get(0).path("connectorId").asText()).isEqualTo("http.rest");

        var got = gate.find(IntegrationCenterPluginProvider.ACTION_GET).handler()
            .handle(JsonNodeFactory.instance.objectNode().put("connectorId", "http.rest"), auth());
        assertThat(got.path("found").asBoolean()).isTrue();
        assertThat(got.path("displayName").asText()).isEqualTo("HTTP REST");

        assertThat(coordinator.disable(PLUGIN_ID, installations.findRequired(PLUGIN_ID).revision()).completed())
            .isTrue();
        assertThat(gate.find(IntegrationCenterPluginProvider.ACTION_LIST)).isNull();
        assertThat(coordinator.uninstall(PLUGIN_ID, installations.findRequired(PLUGIN_ID).revision()).completed())
            .isTrue();
    }

    private PluginContext context(String pluginId, PluginManifest manifest) {
        return new PluginContext() {
            @Override public <T> T service(String serviceId, Class<T> serviceContract) { return null; }
            @Override public Map<String, String> configuration() { return Map.of(); }
        };
    }

    private AuthenticatedContext auth() {
        return new AuthenticatedContext(null, null, null, Map.of());
    }

    private Path resolvePackagedPluginJar() throws Exception {
        Path location = Path.of(IntegrationCenterPluginProvider.class.getProtectionDomain()
            .getCodeSource().getLocation().toURI());
        if (Files.isRegularFile(location) && location.getFileName().toString().endsWith(".jar"))
            return location;
        Path reactorJar = Path.of("..", "framework-plugin-integration", "target",
            "framework-plugin-integration-0.1.0-SNAPSHOT.jar").toAbsolutePath().normalize();
        assertThat(reactorJar)
            .as("Integration plugin JAR must be packaged before Host install acceptance")
            .exists();
        return reactorJar;
    }

    private String sha256(Path path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(Files.readAllBytes(path)));
    }
}
