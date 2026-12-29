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
import io.framework.payment.internal.PaymentAccountAccessConfiguration;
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

/** 支付插件从已打包 JAR 安装到 Host（本机 PostgreSQL；无 Docker 时启用）。 */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
class PaymentAccountHostInstallPostgresTest {
    private static final String PLUGIN_ID = "io.framework.payment";
    private static final String PLUGIN_VERSION = "0.1.0-SNAPSHOT";
    private static final String NAMESPACE = "APP." + PLUGIN_ID;
    private static final String DB = "framework_payment_host";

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
    @Autowired PluginInstallationService installations;
    @Autowired NodeTypeService nodeTypes;
    @Autowired NodeService nodes;
    @Autowired AuthRoleRelationStore roleRelations;
    @Autowired PluginServiceGrantService grants;
    @Autowired SecretCenterService secrets;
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
        jdbc.update("DELETE FROM fw_plugin_payment_refund");
        jdbc.update("DELETE FROM fw_plugin_payment_order");
        jdbc.update("DELETE FROM fw_plugin_payment_refund");
        jdbc.update("DELETE FROM fw_plugin_payment_order");
        jdbc.update("DELETE FROM fw_plugin_payment_account_use");
        jdbc.update("DELETE FROM fw_plugin_payment_account");
        jdbc.update("DELETE FROM fw_secret_material");
        jdbc.update("DELETE FROM fw_secret_ref");
        jdbc.update("DELETE FROM fw_plugin_service_grant WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("DELETE FROM fw_plugin_installation WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("DELETE FROM fw_plugin_node_binding WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update(
                """
            DELETE FROM fw_node WHERE owner_node_id=? AND type_id IN (
              SELECT id FROM fw_node_type WHERE namespace=? AND code='ACCOUNT'
            )
            """,
                PlatformBootstrap.PLATFORM_NODE_ID,
                NAMESPACE);
        jdbc.update("DELETE FROM fw_node_type WHERE namespace=? AND code='ACCOUNT'", NAMESPACE);
        nodeTypes.create(
                new NodeTypeDtos.CreateRequest(
                        NAMESPACE,
                        "ACCOUNT",
                        "Payment Account Catalog",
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
                                "Payment host admin",
                                null));
        var admin = nodes.activatePending(pendingAdmin.id(), pendingAdmin.revision());
        roleRelations.createMembership(
                admin.id(), PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID, admin.id(), null);
        administrator = new AuthenticatedContext(null, null, admin.id(), Map.of());
    }

    @Test
    void installPublishesAccountActionsBindAndResolve() throws Exception {
        Path releaseRoot = Files.createDirectory(directory.resolve("releases"));
        Path pluginJar = resolvePackagedPluginJar();
        Path staged = releaseRoot.resolve("framework-plugin-payment.jar");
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
                PaymentAccountAccessConfiguration.SERVICE_ID,
                PaymentAccountAccessConfiguration.CONTRACT_VERSION,
                administrator);

        secrets.register(
                "secret:pay-platform",
                "PAYMENT",
                "MANAGED",
                "managed://secret:pay-platform",
                "demo.app",
                "host install",
                administrator);
        secrets.putMaterial("secret:pay-platform", "platform-secret", administrator);

        assertThat(gate.find("payment.account.create")).isNotNull();
        assertThat(gate.find("payment.account.bind-scope")).isNotNull();

        AppScope.enter(auth());
        try {
            var created =
                    gate.find("payment.account.create")
                            .handler()
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("accountId", "pay.platform.wechat")
                                            .put("displayName", "Platform WeChat")
                                            .put("channel", "WECHAT")
                                            .put("merchantNo", "100000")
                                            .put("apiSecretRef", "secret:pay-platform")
                                            .put("ownerAppCode", "demo.app"),
                                    auth());
            assertThat(created.path("accountId").asText()).isEqualTo("pay.platform.wechat");

            var bound =
                    gate.find("payment.account.bind-scope")
                            .handler()
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("scopeRef", "store.downtown")
                                            .put("accountId", "pay.platform.wechat"),
                                    auth());
            assertThat(bound.path("status").asText()).isEqualTo("ACTIVE");

            var resolved =
                    gate.find("payment.account.resolve")
                            .handler()
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("channel", "WECHAT")
                                            .set(
                                                    "scopeRefs",
                                                    JsonNodeFactory.instance
                                                            .arrayNode()
                                                            .add("store.downtown")
                                                            .add("merchant.root")),
                                    auth());
            assertThat(resolved.path("configured").asBoolean()).isTrue();
            assertThat(resolved.path("reasonCode").asText()).isEqualTo("BOUND");
            assertThat(resolved.path("account").path("accountId").asText())
                    .isEqualTo("pay.platform.wechat");

            assertThat(gate.find("payment.order.accept")).isNotNull();
            assertThat(gate.find("payment.order.prepay")).isNotNull();
            assertThat(gate.find("payment.order.charge-code")).isNotNull();
            assertThat(gate.find("payment.order.sync-channel")).isNotNull();
            assertThat(gate.find("payment.order.close-channel")).isNotNull();
            assertThat(gate.find("payment.order.cancel-channel")).isNotNull();
            assertThat(gate.find("payment.order.notify-complete")).isNotNull();
            assertThat(gate.find("payment.channel.ingest-notify")).isNotNull();
            assertThat(gate.find("payment.refund.accept")).isNotNull();
            assertThat(gate.find("payment.refund.execute")).isNotNull();
            assertThat(gate.find("payment.refund.sync-channel")).isNotNull();
            assertThat(gate.find("payment.refund.notify-complete")).isNotNull();

            var order =
                    gate.find("payment.order.accept")
                            .handler()
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("orderId", "ord_host_1")
                                            .put("accountId", "pay.platform.wechat")
                                            .put("amountMinor", 199)
                                            .put("currency", "CNY")
                                            .put("subject", "host smoke")
                                            .put("bizRef", "biz.host.1"),
                                    auth());
            assertThat(order.path("accepted").asBoolean()).isTrue();
            assertThat(order.path("orderId").asText()).isEqualTo("ord_host_1");
            assertThat(order.path("status").asText()).isEqualTo("ACCEPTED");

            var refund =
                    gate.find("payment.refund.accept")
                            .handler()
                            .handle(
                                    JsonNodeFactory.instance
                                            .objectNode()
                                            .put("refundId", "rfd_host_1")
                                            .put("orderId", "ord_host_1")
                                            .put("amountMinor", 50)
                                            .put("reason", "host smoke partial"),
                                    auth());
            assertThat(refund.path("accepted").asBoolean()).isTrue();
            assertThat(refund.path("refundId").asText()).isEqualTo("rfd_host_1");
            assertThat(refund.path("status").asText()).isEqualTo("ACCEPTED");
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
                                "framework-plugin-payment",
                                "target",
                                "framework-plugin-payment-0.1.0-SNAPSHOT.jar")
                        .toAbsolutePath()
                        .normalize();
        assertThat(reactorJar)
                .as("Payment plugin JAR must be packaged before Host install acceptance")
                .exists();
        return reactorJar;
    }

    private String sha256(Path path) throws Exception {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }
}
