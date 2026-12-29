package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.plugin.PluginManifest;
import io.framework.core.FrameworkCoreApplication;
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
class PluginNodeLifecyclePostgresTest {
    private static final String PLUGIN_ID = "org.example.node-lifecycle";
    private static final String NODE_NAMESPACE = "APP." + PLUGIN_ID;
    private static final String NODE_TYPE_CODE = "WORKER";
    private static final UUID NODE_TYPE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000091");

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_plugin_node_lifecycle");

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
    @Autowired PluginNodeLifecycleService lifecycle;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformBootstrap bootstrap;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        jdbc.update(
                """
            DELETE FROM fw_node_attr
            WHERE node_id IN (SELECT node_id FROM fw_plugin_node_binding WHERE plugin_id=?)
            """,
                PLUGIN_ID);
        jdbc.update(
                "DELETE FROM fw_node WHERE id IN (SELECT node_id FROM fw_plugin_node_binding WHERE plugin_id=?)",
                PLUGIN_ID);
        jdbc.update("DELETE FROM fw_plugin_node_binding WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update("DELETE FROM fw_node_type WHERE id=?", NODE_TYPE_ID);
        jdbc.update(
                """
            INSERT INTO fw_node_type
                (id, namespace, code, name, registered_by_node_id, status)
            VALUES (?, ?, ?, 'Plugin worker', ?, 'ACTIVE')
            """,
                NODE_TYPE_ID,
                NODE_NAMESPACE,
                NODE_TYPE_CODE,
                PlatformBootstrap.PLATFORM_NODE_ID);
    }

    @Test
    void activatesAndDisablesTheCompleteBoundNodeSet() {
        UUID first = provision("first");
        UUID second = provision("second");

        lifecycle.activatePending(PLUGIN_ID, List.of(first, second));
        assertStatuses(first, second, "ACTIVE");

        lifecycle.disableActive(PLUGIN_ID, List.of(first, second));
        assertStatuses(first, second, "DISABLED");

        lifecycle.enableDisabled(PLUGIN_ID, List.of(first, second));
        assertStatuses(first, second, "ACTIVE");
    }

    @Test
    void rejectsPartialNodeSetWithoutChangingAnyNode() {
        UUID first = provision("first");
        UUID second = provision("second");

        assertThatThrownBy(() -> lifecycle.activatePending(PLUGIN_ID, List.of(first)))
                .isInstanceOf(PluginNodeLifecycleService.PluginNodeLifecycleConflictException.class)
                .hasMessageContaining("complete bound Node set");

        assertStatuses(first, second, "PENDING");
    }

    @Test
    void rejectsMixedStatusesWithoutPartiallyActivatingNodes() {
        UUID first = provision("first");
        UUID second = provision("second");
        jdbc.update("UPDATE fw_node SET status='DISABLED' WHERE id=?", second);

        assertThatThrownBy(() -> lifecycle.activatePending(PLUGIN_ID, List.of(first, second)))
                .isInstanceOf(PluginNodeLifecycleService.PluginNodeLifecycleConflictException.class)
                .hasMessageContaining("must be PENDING");

        assertThat(status(first)).isEqualTo("PENDING");
        assertThat(status(second)).isEqualTo("DISABLED");
    }

    @Test
    void ensuresDisabledIdempotentlyAfterAnInterruptedCleanupAttempt() {
        UUID first = provision("first");
        UUID second = provision("second");
        lifecycle.activatePending(PLUGIN_ID, List.of(first, second));

        lifecycle.ensureDisabled(PLUGIN_ID, List.of(first, second));
        lifecycle.ensureDisabled(PLUGIN_ID, List.of(first, second));

        assertStatuses(first, second, "DISABLED");
    }

    @Test
    void archivesAllBoundNodesAndReleasesTheirBindingsWithoutDeletingThem() {
        UUID first = provision("first");
        UUID second = provision("second");

        lifecycle.archiveBoundNodes(PLUGIN_ID);

        assertStatuses(first, second, "ARCHIVED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM fw_node WHERE id IN (?, ?) AND archived_at IS NOT NULL",
                                Integer.class,
                                first,
                                second))
                .isEqualTo(2);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM fw_plugin_node_binding WHERE plugin_id=? AND status='RELEASED'",
                                Integer.class,
                                PLUGIN_ID))
                .isEqualTo(2);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM fw_node WHERE id IN (?, ?)",
                                Integer.class,
                                first,
                                second))
                .isEqualTo(2);

        lifecycle.archiveBoundNodes(PLUGIN_ID);
        assertStatuses(first, second, "ARCHIVED");
    }

    private UUID provision(String contributionKey) {
        var descriptor =
                new PluginManifest.NodeContributionDescriptor(
                        contributionKey, NODE_NAMESPACE + "/" + NODE_TYPE_CODE, List.of());
        return provisioning.provision(PLUGIN_ID, descriptor).nodeId();
    }

    private void assertStatuses(UUID first, UUID second, String expected) {
        assertThat(status(first)).isEqualTo(expected);
        assertThat(status(second)).isEqualTo(expected);
    }

    private String status(UUID nodeId) {
        return jdbc.queryForObject("SELECT status FROM fw_node WHERE id=?", String.class, nodeId);
    }
}
