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
import io.framework.core.secret.SecretCenterService;
import io.framework.core.secret.SecretMaterialAccessConfiguration;
import io.framework.integration.internal.IntegrationConnectionAccessConfiguration;
import io.framework.integration.internal.IntegrationConnectorCatalogAccessConfiguration;
import io.framework.testing.PostgresTestDatabase;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 验证集成中心从已打包 JAR（非测试 classpath）安装， 并贡献安装后可在 Gate 调用的 Host Node。 */
@SpringBootTest(classes = FrameworkCoreApplication.class)
class IntegrationCenterHostInstallPostgresTest {
    private static final String PLUGIN_ID = "io.framework.integration";
    private static final String PLUGIN_VERSION = "0.1.0-SNAPSHOT";
    private static final String NAMESPACE = "APP." + PLUGIN_ID;
    private static final String CONNECTOR_NODE_TYPE = NAMESPACE + "/CONNECTOR";
    private static final String CONNECTION_NODE_TYPE = NAMESPACE + "/CONNECTION";
    private static final String CONNECTOR_LIST = "integration.connector.list";
    private static final String CONNECTOR_GET = "integration.connector.get";
    private static final String CONNECTION_LIST = "integration.connection.list";
    private static final String CONNECTION_GET = "integration.connection.get";
    private static final String CONNECTION_CREATE = "integration.connection.create";
    private static final String CONNECTION_DELETE = "integration.connection.delete";
    private static final String SYNC_ACCEPT = "integration.connection.sync.accept";
    private static final String SYNC_GET = "integration.connection.sync.get";
    private static final String SYNC_LIST_ACCEPTED = "integration.connection.sync.list-accepted";
    private static final String SYNC_RESOURCE_CREATE =
            "integration.connection.sync.resource.create";
    private static final String SYNC_MAPPING_CREATE = "integration.connection.sync.mapping.create";

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_integration_host");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add(
                "framework.auth.service-token-signing-secret",
                () -> "test-only-signing-secret-at-least-32-bytes-long");
        registry.add(
                "framework.auth.gate-audience-uri", () -> "https://framework.example.test/gate");
        // Keep LOCAL Sync runner from racing accept→list in this smoke.
        registry.add("framework.integration.sync.completion.poll-interval-ms", () -> "3600000");
    }

    @TempDir Path directory;

    @Autowired PluginRuntimeCoordinator coordinator;
    @Autowired PluginInstallationService installations;
    @Autowired NodeTypeService nodeTypes;
    @Autowired NodeService nodes;
    @Autowired AuthRoleRelationStore roleRelations;
    @Autowired SecretCenterService secrets;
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
        jdbc.update("DELETE FROM fw_plugin_integration_sync_job");
        jdbc.update("DELETE FROM fw_plugin_integration_sync_resource");
        jdbc.update("DELETE FROM fw_plugin_integration_sync_mapping");
        jdbc.update("DELETE FROM fw_plugin_integration_webhook_event");
        jdbc.update("DELETE FROM fw_plugin_integration_connection");
        jdbc.update("DELETE FROM fw_secret_material");
        jdbc.update("DELETE FROM fw_secret_ref");
        jdbc.update("DELETE FROM fw_plugin_service_grant WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("DELETE FROM fw_plugin_installation WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("DELETE FROM fw_plugin_node_binding WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update(
                """
            DELETE FROM fw_node WHERE owner_node_id=? AND type_id IN (
              SELECT id FROM fw_node_type WHERE namespace=? AND code IN ('CONNECTOR','CONNECTION')
            )
            """,
                PlatformBootstrap.PLATFORM_NODE_ID,
                NAMESPACE);
        jdbc.update(
                "DELETE FROM fw_node_type WHERE namespace=? AND code IN ('CONNECTOR','CONNECTION')",
                NAMESPACE);
        nodeTypes.create(
                new NodeTypeDtos.CreateRequest(
                        NAMESPACE,
                        "CONNECTOR",
                        "Integration Connector Catalog",
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        null,
                        null,
                        null));
        nodeTypes.create(
                new NodeTypeDtos.CreateRequest(
                        NAMESPACE,
                        "CONNECTION",
                        "Integration Connection Catalog",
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
                                "Integration host admin",
                                null));
        var admin = nodes.activatePending(pendingAdmin.id(), pendingAdmin.revision());
        roleRelations.createMembership(
                admin.id(), PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID, admin.id(), null);
        administrator = new AuthenticatedContext(null, null, admin.id(), Map.of());
    }

    @Test
    void installPublishesConnectorAndConnectionNodeActionsOnTheHostGate() throws Exception {
        Path releaseRoot = Files.createDirectory(directory.resolve("releases"));
        Path pluginJar = resolvePackagedPluginJar();
        Path staged = releaseRoot.resolve("framework-plugin-integration.jar");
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
        assertThat(installed.status()).isEqualTo("ACTIVE");
        assertThat(installations.findRequired(PLUGIN_ID).pluginId()).isEqualTo(PLUGIN_ID);

        grants.grant(
                PLUGIN_ID,
                SecretMaterialAccessConfiguration.SERVICE_ID,
                SecretMaterialAccessConfiguration.CONTRACT_VERSION,
                administrator);
        grants.grant(
                PLUGIN_ID,
                IntegrationConnectorCatalogAccessConfiguration.SERVICE_ID,
                IntegrationConnectorCatalogAccessConfiguration.CONTRACT_VERSION,
                administrator);
        grants.grant(
                PLUGIN_ID,
                IntegrationConnectionAccessConfiguration.SERVICE_ID,
                IntegrationConnectionAccessConfiguration.CONTRACT_VERSION,
                administrator);

        var connectorList = gate.find(CONNECTOR_LIST);
        assertThat(connectorList).isNotNull();
        assertThat(connectorList.nodeType()).isEqualTo(CONNECTOR_NODE_TYPE);
        AppScope.enter(auth());
        try {
            assertThat(
                            connectorList
                                    .handler()
                                    .handle(JsonNodeFactory.instance.objectNode(), auth())
                                    .path("items")
                                    .get(0)
                                    .path("connectorId")
                                    .asText())
                    .isEqualTo("http.rest");
            assertThat(
                            gate.find(CONNECTOR_GET)
                                    .handler()
                                    .handle(
                                            JsonNodeFactory.instance
                                                    .objectNode()
                                                    .put("connectorId", "http.rest"),
                                            auth())
                                    .path("displayName")
                                    .asText())
                    .isEqualTo("HTTP REST");

            var connectionList = gate.find(CONNECTION_LIST);
            assertThat(connectionList).isNotNull();
            assertThat(connectionList.nodeType()).isEqualTo(CONNECTION_NODE_TYPE);
            assertThat(
                            connectionList
                                    .handler()
                                    .handle(JsonNodeFactory.instance.objectNode(), auth())
                                    .path("items"))
                    .isEmpty();
            assertThat(gate.find(CONNECTION_CREATE)).isNotNull();

            secrets.register(
                    "secret:demo-http-rest",
                    "INTEGRATION",
                    "MANAGED",
                    "managed://secret:demo-http-rest",
                    "demo.app",
                    "host install demo",
                    administrator);
            var created =
                    gate.find(CONNECTION_CREATE)
                            .handler()
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("connectionId", "demo.http.rest")
                                            .put("connectorId", "http.rest")
                                            .put("displayName", "Demo HTTP REST")
                                            .put("secretRef", "secret:demo-http-rest")
                                            .put("ownerAppCode", "demo.app"),
                                    auth());
            assertThat(created.path("secretRef").asText()).isEqualTo("secret:demo-http-rest");
            assertThat(created.path("revision").asLong()).isEqualTo(1L);
            assertThat(
                            gate.find(CONNECTION_GET)
                                    .handler()
                                    .handle(
                                            JsonNodeFactory.instance
                                                    .objectNode()
                                                    .put("connectionId", "demo.http.rest"),
                                            auth())
                                    .path("found")
                                    .asBoolean())
                    .isTrue();

            var mappingSpec = JsonNodeFactory.instance.objectNode();
            mappingSpec.putArray("request");
            mappingSpec.putArray("response");
            assertThat(
                            gate.find(SYNC_MAPPING_CREATE)
                                    .handler()
                                    .handle(
                                            JsonNodeFactory.instance
                                                    .objectNode()
                                                    .put("connectionId", "demo.http.rest")
                                                    .put("resourceType", "order")
                                                    .set("spec", mappingSpec),
                                            auth())
                                    .path("revision")
                                    .asLong())
                    .isEqualTo(1L);
            com.fasterxml.jackson.databind.node.ObjectNode resourceCreate =
                    JsonNodeFactory.instance.objectNode();
            resourceCreate.put("connectionId", "demo.http.rest");
            resourceCreate.put("resourceType", "order");
            resourceCreate.put("method", "POST");
            resourceCreate.put("path", "/v1/orders");
            resourceCreate.set("headers", JsonNodeFactory.instance.objectNode());
            resourceCreate.set("query", JsonNodeFactory.instance.objectNode());
            assertThat(
                            gate.find(SYNC_RESOURCE_CREATE)
                                    .handler()
                                    .handle(resourceCreate, auth())
                                    .path("method")
                                    .asText())
                    .isEqualTo("POST");

            var syncAccepted =
                    gate.find(SYNC_ACCEPT)
                            .handler()
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("jobId", "sync_host_1")
                                            .put("connectionId", "demo.http.rest")
                                            .put("direction", "OUTBOUND")
                                            .put("resourceType", "order")
                                            .set(
                                                    "request",
                                                    JsonNodeFactory.instance
                                                            .objectNode()
                                                            .put("cursor", "0")),
                                    auth());
            assertThat(syncAccepted.path("accepted").asBoolean()).isTrue();
            assertThat(syncAccepted.path("status").asText()).isEqualTo("ACCEPTED");
            assertThat(
                            gate.find(SYNC_GET)
                                    .handler()
                                    .handle(
                                            JsonNodeFactory.instance
                                                    .objectNode()
                                                    .put("jobId", "sync_host_1"),
                                            auth())
                                    .path("resourceType")
                                    .asText())
                    .isEqualTo("order");
            assertThat(
                            gate.find(SYNC_LIST_ACCEPTED)
                                    .handler()
                                    .handle(
                                            JsonNodeFactory.instance
                                                    .objectNode()
                                                    .put("connectionId", "demo.http.rest")
                                                    .put("limit", 20),
                                            auth())
                                    .path("items"))
                    .hasSize(1);

            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () ->
                                    gate.find(CONNECTION_DELETE)
                                            .handler()
                                            .handle(
                                                    JsonNodeFactory.instance
                                                            .objectNode()
                                                            .put("connectionId", "demo.http.rest")
                                                            .put("expectedRevision", 1),
                                                    auth()))
                    .hasMessageContaining("ACCEPTED");

            assertThat(
                            jdbc.update(
                                    """
                UPDATE fw_plugin_integration_sync_job
                   SET status = 'FAILED', revision = revision + 1, updated_at = CURRENT_TIMESTAMP
                 WHERE job_id = ?
                """,
                                    "sync_host_1"))
                    .isEqualTo(1);

            assertThat(
                            gate.find(CONNECTION_DELETE)
                                    .handler()
                                    .handle(
                                            JsonNodeFactory.instance
                                                    .objectNode()
                                                    .put("connectionId", "demo.http.rest")
                                                    .put("expectedRevision", 1),
                                            auth())
                                    .path("status")
                                    .asText())
                    .isEqualTo("DISABLED");
        } finally {
            AppScope.clear();
        }

        assertThat(
                        coordinator
                                .disable(
                                        PLUGIN_ID, installations.findRequired(PLUGIN_ID).revision())
                                .completed())
                .isTrue();
        assertThat(gate.find(CONNECTOR_LIST)).isNull();
        assertThat(gate.find(CONNECTION_LIST)).isNull();
        assertThat(
                        coordinator
                                .uninstall(
                                        PLUGIN_ID, installations.findRequired(PLUGIN_ID).revision())
                                .completed())
                .isTrue();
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
                        UUID.fromString("00000000-0000-4000-8000-000000000222").toString(),
                        CallerApps.ATTR_APP_CODE,
                        "demo.app"));
    }

    private Path resolvePackagedPluginJar() {
        Path reactorJar =
                Path.of(
                                "..",
                                "framework-plugin-integration",
                                "target",
                                "framework-plugin-integration-0.1.0-SNAPSHOT.jar")
                        .toAbsolutePath()
                        .normalize();
        assertThat(reactorJar)
                .as("Integration plugin JAR must be packaged before Host install acceptance")
                .exists();
        return reactorJar;
    }

    private String sha256(Path path) throws Exception {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }
}
