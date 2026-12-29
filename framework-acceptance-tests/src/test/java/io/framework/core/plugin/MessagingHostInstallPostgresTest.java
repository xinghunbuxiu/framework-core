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
import io.framework.messaging.internal.MessagingChannelAccessConfiguration;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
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

/** 消息中心插件从已打包 JAR 安装到 Host（本机 PostgreSQL）。 */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
class MessagingHostInstallPostgresTest {
    private static final String PLUGIN_ID = "io.framework.messaging";
    private static final String PLUGIN_VERSION = "0.1.0-SNAPSHOT";
    private static final String NAMESPACE = "APP." + PLUGIN_ID;
    private static final String DB = "framework_messaging_host";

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
        jdbc.update("DELETE FROM fw_plugin_messaging_receipt");
        jdbc.update("DELETE FROM fw_plugin_messaging_inbox");
        jdbc.update("DELETE FROM fw_plugin_messaging_message");
        jdbc.update("DELETE FROM fw_plugin_messaging_channel");
        jdbc.update("DELETE FROM fw_plugin_service_grant WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("DELETE FROM fw_plugin_installation WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("DELETE FROM fw_plugin_node_binding WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update(
                """
            DELETE FROM fw_node WHERE owner_node_id=? AND type_id IN (
              SELECT id FROM fw_node_type WHERE namespace=? AND code='CHANNEL'
            )
            """,
                PlatformBootstrap.PLATFORM_NODE_ID,
                NAMESPACE);
        jdbc.update("DELETE FROM fw_node_type WHERE namespace=? AND code='CHANNEL'", NAMESPACE);
        nodeTypes.create(
                new NodeTypeDtos.CreateRequest(
                        NAMESPACE,
                        "CHANNEL",
                        "Messaging Channel Catalog",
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
                                "Messaging host admin",
                                null));
        var admin = nodes.activatePending(pendingAdmin.id(), pendingAdmin.revision());
        roleRelations.createMembership(
                admin.id(), PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID, admin.id(), null);
        administrator = new AuthenticatedContext(null, null, admin.id(), Map.of());
    }

    @Test
    void installPublishesChannelAndAcceptsSend() throws Exception {
        Path releaseRoot = Files.createDirectory(directory.resolve("releases"));
        Path pluginJar = resolvePackagedPluginJar();
        Path staged = releaseRoot.resolve("framework-plugin-messaging.jar");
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
                MessagingChannelAccessConfiguration.SERVICE_ID,
                MessagingChannelAccessConfiguration.CONTRACT_VERSION,
                administrator);

        assertThat(gate.find("messaging.channel.create")).isNotNull();
        assertThat(gate.find("messaging.message.send")).isNotNull();
        assertThat(gate.find("messaging.channel.update")).isNotNull();

        AppScope.enter(auth());
        try {
            var created =
                    gate.find("messaging.channel.create")
                            .handler()
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("channelId", "msg.email.default")
                                            .put("channelKind", "EMAIL")
                                            .put("displayName", "Default email"),
                                    auth());
            assertThat(created.path("channelId").asText()).isEqualTo("msg.email.default");
            assertThat(created.path("status").asText()).isEqualTo("ACTIVE");

            var accepted =
                    gate.find("messaging.message.send")
                            .handler()
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("messageId", "msg_host_1")
                                            .put("channelId", "msg.email.default")
                                            .put("recipientRef", "user:host-smoke")
                                            .put("subject", "host smoke")
                                            .set(
                                                    "body",
                                                    JsonNodeFactory.instance
                                                            .objectNode()
                                                            .put("ok", true)),
                                    auth());
            assertThat(accepted.path("accepted").asBoolean()).isTrue();
            assertThat(accepted.path("messageId").asText()).isEqualTo("msg_host_1");
            assertThat(accepted.path("status").asText()).isEqualTo("ACCEPTED");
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
                        UUID.fromString("aaaaaaaa-aaaa-bbbb-cccc-dddddddddddd").toString(),
                        CallerApps.ATTR_APP_CODE,
                        "demo.app"));
    }

    private Path resolvePackagedPluginJar() {
        Path reactorJar =
                Path.of(
                                "..",
                                "framework-plugin-messaging",
                                "target",
                                "framework-plugin-messaging-0.1.0-SNAPSHOT.jar")
                        .toAbsolutePath()
                        .normalize();
        assertThat(reactorJar)
                .as("Messaging plugin JAR must be packaged before Host install acceptance")
                .exists();
        return reactorJar;
    }

    private String sha256(Path path) throws Exception {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }
}
