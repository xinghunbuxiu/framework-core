package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.plugin.PluginManifest;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.node.NodeTypeDtos;
import io.framework.core.node.NodeTypeService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.testing.PostgresTestDatabase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(classes = FrameworkCoreApplication.class)
class PluginNodeProvisioningPostgresTest {
    private static final UUID ROOT_ID = PlatformBootstrap.PLATFORM_NODE_ID;
    private static final UUID PLATFORM_TYPE_ID = PlatformBootstrap.PLATFORM_TYPE_ID;

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("framework_plugin_node");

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

    @Autowired PluginNodeProvisioningService provisioning;
    @Autowired NodeTypeService nodeTypes;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired PlatformBootstrap bootstrap;

    private UUID typeId;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        jdbc.update("DELETE FROM fw_plugin_node_binding");
        jdbc.update("DELETE FROM fw_node_relation_audit_event");
        jdbc.update("DELETE FROM fw_node_relation");
        jdbc.update("DELETE FROM fw_platform_role_catalog_entry");
        jdbc.update("DELETE FROM fw_node_attr WHERE node_id <> ?", ROOT_ID);
        jdbc.update("DELETE FROM fw_node WHERE id <> ?", ROOT_ID);
        jdbc.update("DELETE FROM fw_node_type WHERE id <> ?", PLATFORM_TYPE_ID);
        typeId =
                nodeTypes
                        .create(
                                new NodeTypeDtos.CreateRequest(
                                        "APP.org.example.demo",
                                        "RESOURCE",
                                        "Demo Resource",
                                        ROOT_ID,
                                        null,
                                        null,
                                        null,
                                        null,
                                        null))
                        .id();
    }

    @Test
    void repeatedProvisioningPreservesNodeIdentity() {
        var descriptor = descriptor("resource");

        var first = provisioning.provision("org.example.demo", descriptor);
        var second = provisioning.provision("org.example.demo", descriptor);

        assertThat(first.nodeId()).isEqualTo(second.nodeId());
        assertThat(first.nodeId()).isNotEqualTo(ROOT_ID);
        assertThat(first.nodeTypeId()).isEqualTo(typeId);
        assertThat(first.status()).isEqualTo("PENDING");
        assertThat(second.status()).isEqualTo("PENDING");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM fw_node WHERE id=?",
                                Integer.class,
                                first.nodeId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM fw_plugin_node_binding WHERE plugin_id=? AND contribution_key=?",
                                Integer.class,
                                "org.example.demo",
                                "resource"))
                .isEqualTo(1);
    }

    @Test
    void pluginCannotProvisionNodeInAnotherPluginNamespace() {
        assertThatThrownBy(
                        () ->
                                provisioning.provision(
                                        "org.example.demo",
                                        new PluginManifest.NodeContributionDescriptor(
                                                "resource",
                                                "APP.org.other.plugin/RESOURCE",
                                                List.of())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("own APP namespace");
    }

    @Test
    void provisioningContributionSetRollsBackAsOneTransaction() {
        var valid = descriptor("resource");
        var missingType =
                new PluginManifest.NodeContributionDescriptor(
                        "missing", "APP.org.example.demo/MISSING", List.of());

        assertThatThrownBy(
                        () ->
                                provisioning.provisionAll(
                                        "org.example.demo", List.of(valid, missingType)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("not registered and active");

        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM fw_plugin_node_binding WHERE plugin_id=?",
                                Integer.class,
                                "org.example.demo"))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM fw_node WHERE name='resource'",
                                Integer.class))
                .isZero();
    }

    @Test
    void changingNodeTypeRequiresExplicitMigration() {
        var descriptor = descriptor("resource");
        provisioning.provision("org.example.demo", descriptor);

        var anotherType =
                nodeTypes.create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.org.example.demo",
                                "OTHER",
                                "Other Resource",
                                ROOT_ID,
                                null,
                                null,
                                null,
                                null,
                                null));
        var changed =
                new PluginManifest.NodeContributionDescriptor(
                        "resource", "APP.org.example.demo/OTHER", List.of());

        assertThat(anotherType.id()).isNotEqualTo(typeId);
        assertThatThrownBy(() -> provisioning.provision("org.example.demo", changed))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("explicit migration");
    }

    private PluginManifest.NodeContributionDescriptor descriptor(String key) {
        return new PluginManifest.NodeContributionDescriptor(
                key, "APP.org.example.demo/RESOURCE", List.of());
    }
}
