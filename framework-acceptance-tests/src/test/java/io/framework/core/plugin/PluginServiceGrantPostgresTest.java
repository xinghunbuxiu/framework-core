package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.AuthRoleRelationStore;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.testing.PostgresTestDatabase;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(classes = FrameworkCoreApplication.class)
class PluginServiceGrantPostgresTest {
    private static final String PLUGIN_ID = "org.example.grant-test";
    private static final String SECOND_PLUGIN_ID = "org.example.grant-test-two";
    private static final String SERVICE_ID = "framework.identity.read";
    private static final String VERSION = "1.0.0";
    private static final String SHA256 = "b".repeat(64);

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_plugin_grants");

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

    @Autowired PluginServiceGrantService grants;
    @Autowired PluginServiceRegistry registry;
    @Autowired PluginServiceAccessService serviceAccess;
    @Autowired PluginInstallationService installations;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformBootstrap bootstrap;
    @Autowired NodeService nodes;
    @Autowired AuthRoleRelationStore roleRelations;
    @Autowired GateRegistry gate;
    private AuthenticatedContext administratorContext;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        var pendingAdmin =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Plugin grant test administrator " + UUID.randomUUID(),
                                null));
        var admin = nodes.activatePending(pendingAdmin.id(), pendingAdmin.revision());
        roleRelations.createMembership(
                admin.id(), PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID, admin.id(), null);
        administratorContext = new AuthenticatedContext(null, null, admin.id(), Map.of());
        jdbc.update("DELETE FROM fw_plugin_service_grant WHERE plugin_id=?", PLUGIN_ID);
        jdbc.update(
                "DELETE FROM fw_plugin_installation WHERE plugin_id IN (?, ?)",
                PLUGIN_ID,
                SECOND_PLUGIN_ID);
        if (!registry.isRegistered(SERVICE_ID, VERSION)) {
            registry.register(
                    SERVICE_ID,
                    VERSION,
                    PluginContext.class,
                    new PluginContext() {
                        @Override
                        public <T> T service(String serviceId, Class<T> contract) {
                            return null;
                        }

                        @Override
                        public Map<String, String> configuration() {
                            return Map.of();
                        }
                    });
        }
        installations.registerStaged(PLUGIN_ID, "1.0.0", SHA256, SHA256 + ".jar");
    }

    @Test
    void grantAndRevokeAreDurableRevisionGuardedTransitions() {
        var granted = grants.grant(PLUGIN_ID, SERVICE_ID, VERSION, administratorContext);
        assertThat(granted.status()).isEqualTo("GRANTED");
        assertThat(granted.revision()).isEqualTo(1L);
        assertThat(granted.grantedAt()).isNotNull();
        assertThat(granted.revokedAt()).isNull();
        assertThat(grants.isGranted(PLUGIN_ID, SERVICE_ID, VERSION)).isTrue();

        var revoked =
                grants.revoke(PLUGIN_ID, SERVICE_ID, granted.revision(), administratorContext);
        assertThat(revoked.status()).isEqualTo("REVOKED");
        assertThat(revoked.revision()).isEqualTo(2L);
        assertThat(revoked.revokedAt()).isNotNull();
        assertThat(grants.isGranted(PLUGIN_ID, SERVICE_ID, VERSION)).isFalse();

        assertThatThrownBy(
                        () ->
                                grants.revoke(
                                        PLUGIN_ID,
                                        SERVICE_ID,
                                        granted.revision(),
                                        administratorContext))
                .isInstanceOf(PluginServiceGrantService.PluginServiceGrantConflictException.class);

        var regranted =
                grants.regrant(
                        PLUGIN_ID, SERVICE_ID, VERSION, revoked.revision(), administratorContext);
        assertThat(regranted.status()).isEqualTo("GRANTED");
        assertThat(regranted.revision()).isEqualTo(3L);
        assertThat(regranted.revokedAt()).isNull();
        assertThat(grants.isGranted(PLUGIN_ID, SERVICE_ID, VERSION)).isTrue();
    }

    @Test
    void revocationImmediatelyBlocksSubsequentRuntimeResolution() {
        var granted = grants.grant(PLUGIN_ID, SERVICE_ID, VERSION, administratorContext);
        var manifest =
                new PluginManifest(
                        2,
                        PLUGIN_ID,
                        "1.0.0",
                        new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"),
                        List.of(),
                        List.of(new PluginManifest.ServiceRequirement(SERVICE_ID, VERSION)),
                        List.of());

        PluginContext retained =
                serviceAccess.resolve(PLUGIN_ID, manifest, SERVICE_ID, PluginContext.class);
        assertThat(retained.configuration()).isEmpty();

        grants.revoke(PLUGIN_ID, SERVICE_ID, granted.revision(), administratorContext);

        assertThatThrownBy(retained::configuration)
                .isInstanceOf(PluginServiceAccessService.PluginServiceAccessDeniedException.class)
                .hasMessageContaining("has not granted");

        assertThatThrownBy(
                        () ->
                                serviceAccess.resolve(
                                        PLUGIN_ID, manifest, SERVICE_ID, PluginContext.class))
                .isInstanceOf(PluginServiceAccessService.PluginServiceAccessDeniedException.class)
                .hasMessageContaining("has not granted");
    }

    @Test
    void revokedGrantCannotBeReactivatedAfterPluginInstallationIsRemoved() {
        var granted = grants.grant(PLUGIN_ID, SERVICE_ID, VERSION, administratorContext);
        var revoked =
                grants.revoke(PLUGIN_ID, SERVICE_ID, granted.revision(), administratorContext);
        jdbc.update("DELETE FROM fw_plugin_installation WHERE plugin_id=?", PLUGIN_ID);

        assertThatThrownBy(
                        () ->
                                grants.regrant(
                                        PLUGIN_ID,
                                        SERVICE_ID,
                                        VERSION,
                                        revoked.revision(),
                                        administratorContext))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Plugin installation does not exist");
    }

    @Test
    void grantAdministrationActionsAreRegisteredOnTheReservedPluginNode() {
        for (String action : PluginServiceGrantNodeRegistrar.administrativeActionIds()) {
            var entry = gate.find(action);
            assertThat(entry).isNotNull();
            assertThat(entry.nodeId()).isEqualTo(PlatformBootstrap.PLUGIN_NODE_ID);
            assertThat(entry.nodeType())
                    .isEqualTo(io.framework.core.node.NodeCodes.PLUGIN_NODE_TYPE_PATH);
        }
        var statusEnum =
                gate.find(io.framework.core.node.NodeCodes.PLUGIN_SERVICE_GRANT_GET)
                        .declaration()
                        .outputSchema()
                        .path("properties")
                        .path("status")
                        .path("enum");
        assertThat(statusEnum)
                .extracting(JsonNode -> JsonNode.asText())
                .containsExactly("GRANTED", "REVOKED");
    }

    @Test
    void installationReadActionsAreRegisteredWithBoundedAndNonSensitiveSchemas() {
        for (String action :
                List.of(
                        io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_LIST,
                        io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_GET)) {
            var entry = gate.find(action);
            assertThat(entry).isNotNull();
            assertThat(entry.nodeId()).isEqualTo(PlatformBootstrap.PLUGIN_NODE_ID);
            assertThat(entry.nodeType())
                    .isEqualTo(io.framework.core.node.NodeCodes.PLUGIN_NODE_TYPE_PATH);
        }
        var listEntry = gate.find(io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_LIST);
        assertThat(
                        listEntry
                                .declaration()
                                .inputSchema()
                                .path("properties")
                                .path("limit")
                                .path("maximum")
                                .asInt())
                .isEqualTo(100);
        assertThat(
                        listEntry
                                .declaration()
                                .outputSchema()
                                .path("properties")
                                .path("items")
                                .path("items")
                                .path("properties")
                                .has("artifactKey"))
                .isFalse();
        var getStatus =
                gate.find(io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_GET)
                        .declaration()
                        .outputSchema()
                        .path("properties")
                        .path("status")
                        .path("enum");
        assertThat(getStatus)
                .extracting(JsonNode::asText)
                .containsExactlyElementsOf(PluginInstallationStatus.codes());
    }

    @Test
    void platformAdministratorCanListAndGetInstallationRecordsThroughGateHandlers() {
        installations.registerStaged(
                SECOND_PLUGIN_ID, VERSION, "c".repeat(64), "c".repeat(64) + ".jar");
        ObjectMapper mapper = new ObjectMapper();
        JsonNode listed =
                gate.find(io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_LIST)
                        .handler()
                        .handle(mapper.createObjectNode().put("limit", 1), administratorContext);
        assertThat(listed.path("items").size()).isEqualTo(1);
        assertThat(listed.path("items").get(0).path("pluginId").asText()).isEqualTo(PLUGIN_ID);
        assertThat(listed.path("items").get(0).path("status").asText()).isEqualTo("STAGED");
        assertThat(listed.path("items").get(0).has("artifactKey")).isFalse();
        assertThat(listed.path("nextAfterPluginId").asText()).isEqualTo(PLUGIN_ID);
        JsonNode secondPage =
                gate.find(io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_LIST)
                        .handler()
                        .handle(
                                mapper.createObjectNode()
                                        .put("limit", 1)
                                        .put("afterPluginId", PLUGIN_ID),
                                administratorContext);
        assertThat(secondPage.path("items").size()).isEqualTo(1);
        assertThat(secondPage.path("items").get(0).path("pluginId").asText())
                .isEqualTo(SECOND_PLUGIN_ID);
        assertThat(secondPage.path("nextAfterPluginId").isNull()).isTrue();

        JsonNode fetched =
                gate.find(io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_GET)
                        .handler()
                        .handle(
                                mapper.createObjectNode().put("pluginId", PLUGIN_ID),
                                administratorContext);
        assertThat(fetched.path("pluginId").asText()).isEqualTo(PLUGIN_ID);
        assertThat(fetched.path("artifactSha256").asText()).isEqualTo(SHA256);
        assertThat(fetched.path("revision").asLong()).isEqualTo(1L);
        assertThat(fetched.path("failureCode").isNull()).isTrue();
        assertThat(fetched.path("installedAt").isNull()).isTrue();

        assertThatThrownBy(
                        () ->
                                gate.find(io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_LIST)
                                        .handler()
                                        .handle(
                                                mapper.createObjectNode().put("limit", 0),
                                                administratorContext))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                gate.find(io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_GET)
                                        .handler()
                                        .handle(
                                                mapper.createObjectNode()
                                                        .put("pluginId", "org.example.missing"),
                                                administratorContext))
                .isInstanceOf(PluginInstallationService.PluginInstallationNotFoundException.class);
    }

    @Test
    void nonAdministratorHumanCannotReadInstallationRecordsThroughGateHandlers() {
        var pendingHuman =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Non-admin plugin installation test " + UUID.randomUUID(),
                                null));
        var human = nodes.activatePending(pendingHuman.id(), pendingHuman.revision());
        var nonAdministrator = new AuthenticatedContext(null, null, human.id(), Map.of());
        ObjectMapper mapper = new ObjectMapper();

        assertThatThrownBy(
                        () ->
                                gate.find(io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_LIST)
                                        .handler()
                                        .handle(
                                                mapper.createObjectNode().put("limit", 10),
                                                nonAdministrator))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(
                        () ->
                                gate.find(io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_GET)
                                        .handler()
                                        .handle(
                                                mapper.createObjectNode()
                                                        .put("pluginId", PLUGIN_ID),
                                                nonAdministrator))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(
                        () ->
                                gate.find(io.framework.core.node.NodeCodes.PLUGIN_RUNTIME_DISABLE)
                                        .handler()
                                        .handle(
                                                mapper.createObjectNode()
                                                        .put("pluginId", PLUGIN_ID)
                                                        .put("expectedRevision", 1),
                                                nonAdministrator))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void runtimeLifecycleActionsAreRegisteredWithRevisionGuardedSchemas() {
        for (String action : io.framework.core.node.NodeCodes.pluginRuntimeLifecycleActionIds()) {
            var entry = gate.find(action);
            assertThat(entry).isNotNull();
            assertThat(entry.nodeId()).isEqualTo(PlatformBootstrap.PLUGIN_NODE_ID);
            assertThat(entry.declaration().inputSchema().path("required"))
                    .extracting(JsonNode::asText)
                    .contains("pluginId", "expectedRevision");
            assertThat(
                            entry.declaration()
                                    .outputSchema()
                                    .path("properties")
                                    .path("outcome")
                                    .path("enum"))
                    .extracting(JsonNode::asText)
                    .containsExactlyElementsOf(PluginLifecycleOutcome.codes());
            assertThat(entry.declaration().outputSchema().path("properties").has("artifactKey"))
                    .isFalse();
        }
    }

    @Test
    void firstPartyInstallActionsAreRegisteredWithoutCallerControlledArtifactLocators() {
        var install = gate.find(io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_INSTALL);
        assertThat(install).isNotNull();
        assertThat(install.declaration().inputSchema().path("required"))
                .extracting(JsonNode::asText)
                .containsExactlyInAnyOrder("pluginId", "pluginVersion");
        assertThat(install.declaration().inputSchema().path("properties").has("path")).isFalse();
        assertThat(install.declaration().inputSchema().path("properties").has("url")).isFalse();
        assertThat(install.declaration().inputSchema().path("properties").has("artifactKey"))
                .isFalse();
        assertThat(install.declaration().inputSchema().path("properties").has("jar")).isFalse();

        var releases =
                gate.find(io.framework.core.node.NodeCodes.PLUGIN_INSTALLATION_RELEASES_LIST);
        assertThat(releases).isNotNull();
        assertThat(
                        releases.declaration()
                                .outputSchema()
                                .path("properties")
                                .path("items")
                                .path("items")
                                .path("properties")
                                .has("artifactKey"))
                .isFalse();
        assertThat(
                        releases.declaration()
                                .outputSchema()
                                .path("properties")
                                .path("items")
                                .path("items")
                                .path("properties")
                                .has("path"))
                .isFalse();

        ObjectMapper mapper = new ObjectMapper();
        assertThatThrownBy(
                        () ->
                                install.handler()
                                        .handle(
                                                mapper.createObjectNode()
                                                        .put("pluginId", PLUGIN_ID)
                                                        .put("pluginVersion", VERSION),
                                                administratorContext))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("release-root");
    }

    @Test
    void nonAdministratorHumanCannotMutatePluginServiceGrants() {
        var pendingHuman =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Non-admin plugin grant test " + UUID.randomUUID(),
                                null));
        var human = nodes.activatePending(pendingHuman.id(), pendingHuman.revision());
        var nonAdministrator = new AuthenticatedContext(null, null, human.id(), Map.of());

        assertThatThrownBy(() -> grants.grant(PLUGIN_ID, SERVICE_ID, VERSION, nonAdministrator))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> grants.findRequired(PLUGIN_ID, SERVICE_ID, nonAdministrator))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void refusesGrantWhenServiceVersionIsNotRegistered() {
        assertThatThrownBy(() -> grants.grant(PLUGIN_ID, SERVICE_ID, "2.0.0", administratorContext))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not registered");
        assertThatThrownBy(() -> grants.findRequired(PLUGIN_ID, SERVICE_ID, administratorContext))
                .isInstanceOf(PluginServiceGrantService.PluginServiceGrantNotFoundException.class);
    }

    @Test
    void refusesGrantForUnknownPluginInstallation() {
        assertThatThrownBy(
                        () ->
                                grants.grant(
                                        "org.example.unknown",
                                        SERVICE_ID,
                                        VERSION,
                                        administratorContext))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not exist");
    }
}
