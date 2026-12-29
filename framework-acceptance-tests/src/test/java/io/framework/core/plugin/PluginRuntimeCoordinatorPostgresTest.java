package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.gate.AuthPolicyRegistry;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.NodeTypeDtos;
import io.framework.core.node.NodeTypeService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.testing.PostgresTestDatabase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(classes = FrameworkCoreApplication.class)
class PluginRuntimeCoordinatorPostgresTest {
    private static final String PLUGIN_ID = "org.example.coordinator";
    private static final String NAMESPACE = "APP." + PLUGIN_ID;
    private static final String ACTION = "coordinator.execute";
    private static final String PROVIDER_CLASS = "io.test.coordinator.TestProvider";

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_plugin_coordinator");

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
    }

    @TempDir Path directory;

    @Autowired PluginRuntimeCoordinator coordinator;
    @Autowired PluginInstallationService installations;
    @Autowired NodeTypeService nodeTypes;
    @Autowired PluginNodeProvisioningService provisioning;
    @Autowired PluginNodeLifecycleService nodeLifecycle;
    @Autowired GateRegistry gate;
    @Autowired AuthPolicyRegistry authPolicies;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired PlatformBootstrap bootstrap;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        try {
            coordinator.shutdown();
        } catch (RuntimeException ignored) {
            // Previous tests may leave incomplete cleanup; durable rows are reset below.
        }
        jdbc.update("DELETE FROM fw_plugin_installation WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("DELETE FROM fw_plugin_node_binding WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update(
                """
            DELETE FROM fw_node_attr
            WHERE node_id IN (
                SELECT id FROM fw_node WHERE owner_node_id=? AND name='resource'
            )
            """,
                PlatformBootstrap.PLATFORM_NODE_ID);
        jdbc.update(
                "DELETE FROM fw_node WHERE owner_node_id=? AND name='resource'",
                PlatformBootstrap.PLATFORM_NODE_ID);
        jdbc.update("DELETE FROM fw_node_type WHERE namespace=? AND code='RESOURCE'", NAMESPACE);
        nodeTypes.create(
                new NodeTypeDtos.CreateRequest(
                        NAMESPACE,
                        "RESOURCE",
                        "Coordinator Resource",
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        null,
                        null,
                        null));
    }

    @Test
    void installsPersistsStartsActivatesAndPublishesEveryProjection() throws Exception {
        Path source = Files.createDirectory(directory.resolve("plugin-source"));
        Path jar = buildPluginJar(source);
        Files.writeString(
                source.resolve("coordinator.jar.sha256"), sha256(jar), StandardCharsets.US_ASCII);

        var pipeline =
                new PluginArtifactPipeline(
                        directory.resolve("staging"), directory.resolve("artifact-store"), mapper);
        try (var scanned = pipeline.scan(source, "0.1.0-SNAPSHOT")) {
            var result = coordinator.install(scanned, scanned.plugins().get(0), context());

            assertThat(result.pluginId()).isEqualTo(PLUGIN_ID);
            assertThat(result.nodeIds()).hasSize(1);
            assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT status FROM fw_node WHERE id=?",
                                    String.class,
                                    result.nodeIds().get(0)))
                    .isEqualTo("ACTIVE");
            assertThat(gate.find(ACTION)).isNotNull();
            assertThat(authPolicies.find(ACTION)).isNotNull();
            assertThat(gate.find(ACTION).nodeId()).isEqualTo(result.nodeIds().get(0));

            var active = installations.findRequired(PLUGIN_ID);
            assertThatThrownBy(() -> coordinator.disable(PLUGIN_ID, active.revision() - 1))
                    .isInstanceOf(
                            PluginInstallationService.PluginInstallationConflictException.class)
                    .hasMessageContaining("revision conflict");
            assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("ACTIVE");
            assertThat(gate.find(ACTION)).isNotNull();

            var disabled = coordinator.disable(PLUGIN_ID, active.revision());
            assertThat(disabled.completed()).isTrue();
            assertThat(disabled.outcome()).isEqualTo(PluginLifecycleOutcome.COMPLETED);
            assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("DISABLED");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT status FROM fw_node WHERE id=?",
                                    String.class,
                                    result.nodeIds().get(0)))
                    .isEqualTo("DISABLED");
            assertThat(gate.find(ACTION)).isNull();

            var enabled =
                    coordinator.enable(
                            PLUGIN_ID,
                            installations.findRequired(PLUGIN_ID).revision(),
                            pipeline,
                            "0.1.0-SNAPSHOT",
                            (ignored, manifest) -> context());
            assertThat(enabled.completed()).isTrue();
            assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("ACTIVE");
            assertThat(gate.find(ACTION)).isNotNull();
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT status FROM fw_node WHERE id=?",
                                    String.class,
                                    result.nodeIds().get(0)))
                    .isEqualTo("ACTIVE");

            assertThat(
                            coordinator
                                    .disable(
                                            PLUGIN_ID,
                                            installations.findRequired(PLUGIN_ID).revision())
                                    .completed())
                    .isTrue();
            assertThat(
                            coordinator
                                    .uninstall(
                                            PLUGIN_ID,
                                            installations.findRequired(PLUGIN_ID).revision())
                                    .completed())
                    .isTrue();
            assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("UNINSTALLING");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT status FROM fw_node WHERE id=?",
                                    String.class,
                                    result.nodeIds().get(0)))
                    .isEqualTo("ARCHIVED");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT status FROM fw_plugin_node_binding WHERE plugin_id=?",
                                    String.class,
                                    PLUGIN_ID))
                    .isEqualTo("RELEASED");

            var reinstalled = coordinator.install(scanned, scanned.plugins().get(0), context());
            assertThat(reinstalled.nodeIds()).containsExactly(result.nodeIds().get(0));
            assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT status FROM fw_node WHERE id=?",
                                    String.class,
                                    result.nodeIds().get(0)))
                    .isEqualTo("ACTIVE");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT status FROM fw_plugin_node_binding WHERE plugin_id=?",
                                    String.class,
                                    PLUGIN_ID))
                    .isEqualTo("BOUND");
            assertThat(gate.find(ACTION)).isNotNull();
            assertThat(gate.find(ACTION).nodeId()).isEqualTo(result.nodeIds().get(0));
        }
    }

    @Test
    void installsFromConfiguredFirstPartyReleaseRootByIdentityAndVersion() throws Exception {
        Path releaseRoot = Files.createDirectory(directory.resolve("first-party-releases"));
        Path jar = buildPluginJar(releaseRoot);
        Files.writeString(
                releaseRoot.resolve(jar.getFileName().toString() + ".sha256"),
                sha256(jar),
                StandardCharsets.US_ASCII);

        var pipeline =
                new PluginArtifactPipeline(
                        directory.resolve("release-staging"),
                        directory.resolve("release-store"),
                        mapper);
        var releases = new FirstPartyPluginReleaseSource(releaseRoot, pipeline, "0.1.0-SNAPSHOT");
        assertThat(releases.listReleases()).hasSize(1);
        assertThat(releases.listReleases().get(0).pluginId()).isEqualTo(PLUGIN_ID);

        assertThatThrownBy(
                        () ->
                                coordinator.installFromRelease(
                                        PLUGIN_ID,
                                        "9.9.9",
                                        releases,
                                        (ignored, manifest) -> context()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No first-party release");

        var installed =
                coordinator.installFromRelease(
                        PLUGIN_ID, "1.0.0", releases, (ignored, manifest) -> context());
        assertThat(installed.completed()).isTrue();
        assertThat(installed.status()).isEqualTo("ACTIVE");
        assertThat(gate.find(ACTION)).isNotNull();
        // Missing version still fails closed even while the same pluginId is ACTIVE.
        assertThatThrownBy(
                        () ->
                                coordinator.installFromRelease(
                                        PLUGIN_ID,
                                        "9.9.9",
                                        releases,
                                        (ignored, manifest) -> context()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No first-party release");
        assertThatThrownBy(
                        () ->
                                coordinator.installFromRelease(
                                        PLUGIN_ID,
                                        "1.0.0",
                                        releases,
                                        (ignored, manifest) -> context()))
                .isInstanceOf(PluginInstallationService.PluginInstallationConflictException.class)
                .hasMessageContaining("in-process runtime");

        assertThat(
                        coordinator
                                .disable(
                                        PLUGIN_ID, installations.findRequired(PLUGIN_ID).revision())
                                .completed())
                .isTrue();
        assertThat(
                        coordinator
                                .uninstall(
                                        PLUGIN_ID, installations.findRequired(PLUGIN_ID).revision())
                                .completed())
                .isTrue();
    }

    @Test
    void activeInstallationWithoutRuntimeHandleFailsClosedOnUninstall() throws Exception {
        Path source = Files.createDirectory(directory.resolve("fail-closed-source"));
        Path jar = buildPluginJar(source);
        Files.writeString(
                source.resolve("coordinator.jar.sha256"), sha256(jar), StandardCharsets.US_ASCII);

        var pipeline =
                new PluginArtifactPipeline(
                        directory.resolve("fail-closed-staging"),
                        directory.resolve("fail-closed-store"),
                        mapper);
        try (var scanned = pipeline.scan(source, "0.1.0-SNAPSHOT")) {
            coordinator.install(scanned, scanned.plugins().get(0), context());
            coordinator.shutdown();
            assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("ACTIVE");
            assertThatThrownBy(
                            () ->
                                    coordinator.uninstall(
                                            PLUGIN_ID,
                                            installations.findRequired(PLUGIN_ID).revision()))
                    .isInstanceOf(
                            PluginInstallationService.PluginInstallationConflictException.class)
                    .hasMessageContaining("no process-local runtime");
            assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("ACTIVE");
        }
    }

    @Test
    void recoversActiveRuntimeByRescanningTheDurableArtifact() throws Exception {
        Path source = Files.createDirectory(directory.resolve("recovery-source"));
        Path jar = buildPluginJar(source);
        String digest = sha256(jar);
        Files.writeString(
                source.resolve("coordinator.jar.sha256"), digest, StandardCharsets.US_ASCII);

        var pipeline =
                new PluginArtifactPipeline(
                        directory.resolve("recovery-staging"),
                        directory.resolve("recovery-store"),
                        mapper);
        PluginArtifact stored;
        List<java.util.UUID> nodeIds;
        try (var scanned = pipeline.scan(source, "0.1.0-SNAPSHOT")) {
            stored = scanned.persist(scanned.plugins().get(0));
            var installation =
                    installations.registerStaged(PLUGIN_ID, "1.0.0", digest, digest + ".jar");
            var provisioned =
                    provisioning.provisionAll(PLUGIN_ID, stored.manifest().nodeContributions());
            nodeIds =
                    provisioned.stream()
                            .map(PluginNodeProvisioningService.ProvisionedNode::nodeId)
                            .toList();
            installation =
                    installations.transition(PLUGIN_ID, "PROVISIONED", installation.revision());
            installation = installations.transition(PLUGIN_ID, "STARTED", installation.revision());
            nodeLifecycle.activatePending(PLUGIN_ID, nodeIds);
            installations.transition(PLUGIN_ID, "ACTIVE", installation.revision());
        }

        var unavailableContext =
                coordinator.recoverActiveInstallations(
                        pipeline,
                        "0.1.0-SNAPSHOT",
                        (ignored, manifest) -> {
                            throw new IllegalStateException("service registry is not ready");
                        });
        assertThat(unavailableContext.failures()).hasSize(1);
        assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("ACTIVE");

        var report =
                coordinator.recoverActiveInstallations(
                        pipeline, "0.1.0-SNAPSHOT", (ignored, manifest) -> context());

        assertThat(report.failures()).isEmpty();
        assertThat(report.recovered()).hasSize(1);
        var recovered = report.recovered().get(0);
        assertThat(recovered.nodeIds()).containsExactlyElementsOf(nodeIds);
        assertThat(gate.find(ACTION)).isNotNull();
        assertThat(authPolicies.find(ACTION)).isNotNull();
        assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("ACTIVE");

        coordinator.shutdown();
        assertThat(gate.find(ACTION)).isNull();
        assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("ACTIVE");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM fw_node WHERE id=?",
                                String.class,
                                nodeIds.get(0)))
                .isEqualTo("ACTIVE");

        PluginContextFactory restartedContextFactory =
                new PluginContextFactory() {
                    @Override
                    public PluginContext create(String pluginId, PluginManifest manifest) {
                        return context();
                    }
                };
        var restarted =
                coordinator.recoverActiveInstallations(
                        pipeline, "0.1.0-SNAPSHOT", restartedContextFactory);
        assertThat(restarted.failures()).isEmpty();
        assertThat(restarted.recovered()).hasSize(1);
        assertThat(gate.find(ACTION)).isNotNull();

        assertThat(coordinator.disable(PLUGIN_ID)).isTrue();
        assertThat(coordinator.uninstall(PLUGIN_ID)).isTrue();
        assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("UNINSTALLING");
    }

    private PluginContext context() {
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

    private Path buildPluginJar(Path sourceDirectory) throws Exception {
        Path sourceRoot = directory.resolve("provider-source");
        Path classes = directory.resolve("provider-classes");
        Path source = sourceRoot.resolve("io/test/coordinator/TestProvider.java");
        Files.createDirectories(source.getParent());
        Files.createDirectories(classes);
        Files.writeString(source, providerSource(), StandardCharsets.UTF_8);

        var compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("Tests require a JDK compiler");
        String classpath =
                System.getProperty("java.class.path")
                        + System.getProperty("path.separator")
                        + System.getProperty("surefire.test.class.path", "");
        int result =
                compiler.run(
                        null,
                        null,
                        null,
                        "-proc:none",
                        "-classpath",
                        classpath,
                        "-d",
                        classes.toString(),
                        source.toString());
        if (result != 0)
            throw new IllegalStateException("Cannot compile coordinator test provider");

        var schema = JsonNodeFactory.instance.objectNode().put("type", "object");
        var entry =
                new NodeManifest.Entry(
                        ACTION,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        schema,
                        schema);
        var contribution =
                new PluginManifest.NodeContributionDescriptor(
                        "resource", NAMESPACE + "/RESOURCE", List.of(entry));
        var manifest =
                new PluginManifest(
                        2,
                        PLUGIN_ID,
                        "1.0.0",
                        new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"),
                        List.of(),
                        List.of(),
                        List.of(contribution));

        Path jar = sourceDirectory.resolve("coordinator.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            add(output, PluginScanner.MANIFEST_ENTRY, mapper.writeValueAsBytes(manifest));
            add(
                    output,
                    PluginScanner.README_ENTRY,
                    "# Test plugin\n\nHuman install notes.\n".getBytes(StandardCharsets.UTF_8));
            add(
                    output,
                    PluginScanner.AI_CONTRACT_ENTRY,
                    "# AI contract\n\nBoundary for tests.\n".getBytes(StandardCharsets.UTF_8));
            add(
                    output,
                    PluginScanner.PROVIDER_ENTRY,
                    (PROVIDER_CLASS + "\n").getBytes(StandardCharsets.UTF_8));
            add(
                    output,
                    "io/test/coordinator/TestProvider.class",
                    Files.readAllBytes(classes.resolve("io/test/coordinator/TestProvider.class")));
        }
        return jar;
    }

    private String providerSource() {
        return """
            package io.test.coordinator;
            import io.framework.api.plugin.FrameworkPluginProvider;
            import io.framework.api.plugin.PluginContext;
            import io.framework.api.plugin.NodeContribution;
            import java.util.Collection;
            import java.util.List;
            import java.util.Map;
            public final class TestProvider implements FrameworkPluginProvider {
                public String pluginId() { return "org.example.coordinator"; }
                public Collection<NodeContribution> contribute(PluginContext context) {
                    return List.of(new NodeContribution("resource", Map.of(
                        "coordinator.execute", (input, authenticated) -> input
                    )));
                }
            }
            """;
    }

    private String sha256(Path path) throws Exception {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }

    private void add(JarOutputStream output, String name, byte[] bytes) throws IOException {
        output.putNextEntry(new JarEntry(name));
        output.write(bytes);
        output.closeEntry();
    }
}
