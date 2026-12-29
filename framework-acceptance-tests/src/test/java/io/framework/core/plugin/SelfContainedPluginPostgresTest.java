package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import io.framework.core.node.PlatformBootstrap;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A bare Core receives complete business plugins through the real artifact installation path. */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SelfContainedPluginPostgresTest {
    private static final String DATABASE = "framework_self_contained_test";
    private static final String VERSION = "0.1.0-SNAPSHOT";

    @BeforeAll
    static void prepare() {
        LocalPostgresSupport.recreateDatabase(DATABASE);
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> LocalPostgresSupport.jdbcUrl(DATABASE));
        properties.add("spring.datasource.username", () -> LocalPostgresSupport.USER);
        properties.add("spring.datasource.password", () -> LocalPostgresSupport.PASSWORD);
        properties.add(
                "framework.auth.service-token-signing-secret",
                () -> "self-contained-test-only-signing-key-at-least-32-bytes");
        properties.add("framework.auth.gate-audience-uri", () -> "https://framework.test/gate");
    }

    @TempDir Path directory;
    @Autowired PluginRuntimeCoordinator coordinator;
    @Autowired PluginInstallationService installations;
    @Autowired PluginServiceGrantService grants;
    @Autowired PluginServiceCatalog exports;
    @Autowired GateRegistry gate;
    @Autowired PlatformBootstrap bootstrap;
    @Autowired NodeService nodes;
    @Autowired AuthRoleRelationStore roles;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired ApplicationContext root;

    @Test
    void installsAllBusinessRuntimesAndKeepsCoreEmptyThenDrainsAndRecoversStorage()
            throws Exception {
        bootstrap.initialize();
        // An installed plugin must not reuse a same-named parent CGLIB proxy class.
        var parentTarget =
                new io.framework.payment.internal.PaymentAccountStore(
                        root.getBean(org.jooq.DSLContext.class));
        var parentProxyFactory = new ProxyFactory(parentTarget);
        parentProxyFactory.setProxyTargetClass(true);
        assertThat(parentProxyFactory.getProxy().getClass().getSuperclass())
                .isEqualTo(parentTarget.getClass());
        List<String> domains =
                List.of(
                        "integration",
                        "organization",
                        "event",
                        "storage",
                        "messaging",
                        "scheduler",
                        "workflow",
                        "payment",
                        "search",
                        "reporting",
                        "ai",
                        "device");
        for (String domain : domains) {
            assertThat(exports.ownedBy("io.framework." + domain)).isEmpty();
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_name LIKE ?",
                                    Integer.class,
                                    "fw_plugin_" + domain + "_%"))
                    .isZero();
        }
        Path releases = Files.createDirectory(directory.resolve("releases"));
        for (String domain : domains) {
            String artifact = "framework-plugin-" + domain;
            Path jar = Path.of("..", artifact, "target", artifact + "-" + VERSION + ".jar");
            Path target = Files.copy(jar, releases.resolve(artifact + ".jar"));
            Files.writeString(
                    Path.of(target + ".sha256"),
                    HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256")
                                            .digest(Files.readAllBytes(target))));
        }
        var pipeline =
                new PluginArtifactPipeline(
                        directory.resolve("staging"), directory.resolve("store"), mapper);
        var source = new FirstPartyPluginReleaseSource(releases, pipeline, VERSION);
        for (String domain : domains) {
            assertThat(
                            coordinator
                                    .installFromRelease(
                                            "io.framework." + domain,
                                            VERSION,
                                            source,
                                            this::context)
                                    .completed())
                    .as("install %s using only its packaged runtime", domain)
                    .isTrue();
            assertThat(exports.ownedBy("io.framework." + domain)).isNotEmpty();
        }
        assertThat(root.getBeanDefinitionNames())
                .noneMatch(
                        name ->
                                name.equals("storageObjectService")
                                        || name.equals("integrationConnectionService"));
        assertThat(jdbc.queryForObject("SELECT lineage FROM fw_core_schema_lineage", String.class))
                .isEqualTo("platform");

        var pending =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Plugin test administrator",
                                null));
        var administratorNode = nodes.activatePending(pending.id(), pending.revision());
        roles.createMembership(
                administratorNode.id(),
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                administratorNode.id(),
                null);
        var administrator = new AuthenticatedContext(null, null, administratorNode.id(), Map.of());
        Path companyJar = IndependentPluginFixture.build(directory);
        Path companyRelease = Files.copy(companyJar, releases.resolve(companyJar.getFileName()));
        Files.writeString(
                Path.of(companyRelease + ".sha256"),
                HexFormat.of()
                        .formatHex(
                                MessageDigest.getInstance("SHA-256")
                                        .digest(Files.readAllBytes(companyRelease))));
        assertThat(
                        coordinator
                                .installFromRelease(
                                        "company.orders", VERSION, source, this::context)
                                .completed())
                .isTrue();
        grants.grant("company.orders", "company.orders.store", "1.0.0", administrator);
        assertThat(
                        gate.find("company.orders.echo")
                                .handler()
                                .handle(
                                        mapper.createObjectNode().put("message", "independent"),
                                        administrator)
                                .path("message")
                                .asText())
                .isEqualTo("independent");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT to_regclass('public.fw_plugin_orders_record') IS NOT NULL",
                                Boolean.class))
                .isTrue();
        gate.find("company.orders.echo")
                .handler()
                .handle(mapper.createObjectNode().put("message", "fail-cleanup"), administrator);
        assertThatThrownBy(
                        () ->
                                coordinator.disable(
                                        "company.orders",
                                        installations.findRequired("company.orders").revision()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("retryable company cleanup");
        assertThat(gate.find("company.orders.echo")).isNull();
        assertThat(installations.findRequired("company.orders").status()).isEqualTo("DISABLING");
        assertThat(
                        coordinator
                                .retryPendingCleanup(
                                        "company.orders",
                                        installations.findRequired("company.orders").revision())
                                .completed())
                .isTrue();
        assertThat(exports.ownedBy("company.orders")).isEmpty();
        grants.grant("io.framework.storage", "framework.storage.object", "1.0.0", administrator);
        for (String owner : List.of("company.a", "company.b")) {
            var identity = identity(owner);
            AppScope.enter(identity);
            try {
                var result =
                        gate.find("storage.object.put")
                                .handler()
                                .handle(
                                        mapper.createObjectNode()
                                                .put("objectId", "file.same")
                                                .put("displayName", owner)
                                                .put("contentType", "text/plain")
                                                .put(
                                                        "contentBase64",
                                                        Base64.getEncoder()
                                                                .encodeToString(
                                                                        owner.getBytes(
                                                                                java.nio.charset
                                                                                        .StandardCharsets
                                                                                        .UTF_8))),
                                        identity);
                assertThat(result.path("ownerAppCode").asText()).isEqualTo(owner);
                var listing =
                        gate.find("storage.object.list")
                                .handler()
                                .handle(mapper.createObjectNode(), identity);
                assertThat(listing.path("items")).hasSize(1);
                assertThat(listing.path("items").get(0).path("ownerAppCode").asText())
                        .isEqualTo(owner);
            } finally {
                AppScope.clear();
            }
        }
        for (int index = domains.size() - 1; index >= 0; index--) {
            String id = "io.framework." + domains.get(index);
            assertThat(
                            coordinator
                                    .disable(id, installations.findRequired(id).revision())
                                    .completed())
                    .isTrue();
            assertThat(exports.ownedBy(id)).isEmpty();
        }
        assertThat(gate.find("storage.object.put")).isNull();
        assertThat(
                        coordinator
                                .enable(
                                        "io.framework.storage",
                                        installations
                                                .findRequired("io.framework.storage")
                                                .revision(),
                                        pipeline,
                                        VERSION,
                                        this::context)
                                .completed())
                .isTrue();
        coordinator.shutdown();
        assertThat(exports.ownedBy("io.framework.storage")).isEmpty();
        var recovered = coordinator.recoverActiveInstallations(pipeline, VERSION, this::context);
        assertThat(recovered.failures()).isEmpty();
        assertThat(recovered.recovered())
                .extracting(PluginRuntimeCoordinator.InstallationResult::pluginId)
                .containsExactly("io.framework.storage");
        assertThat(gate.find("storage.object.put")).isNotNull();
        coordinator.shutdown();
    }

    private PluginContext context(String id, PluginManifest manifest) {
        return new PluginContext() {
            @Override
            public <T> T service(String serviceId, Class<T> contract) {
                throw new AssertionError("delegate must not resolve services");
            }

            @Override
            public Map<String, String> configuration() {
                return Map.of();
            }
        };
    }

    private AuthenticatedContext identity(String owner) {
        return new AuthenticatedContext(
                null,
                null,
                null,
                Map.of(
                        CallerApps.ATTR_APP_NODE_ID,
                        UUID.nameUUIDFromBytes(
                                        owner.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                                .toString(),
                        CallerApps.ATTR_APP_CODE,
                        owner));
    }
}
