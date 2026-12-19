package io.framework.core.secret;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.AuthRoleRelationStore;
import io.framework.core.node.NodeCodes;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.plugin.PluginServiceRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(classes = FrameworkCoreApplication.class)
class SecretCenterPostgresTest {
    private static final String HANDLE = "secret:demo-http-rest";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("framework_secret_center")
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

    @Autowired SecretCenterService secrets;
    @Autowired PlatformBootstrap bootstrap;
    @Autowired NodeService nodes;
    @Autowired AuthRoleRelationStore roleRelations;
    @Autowired GateRegistry gate;
    @Autowired PluginServiceRegistry serviceRegistry;
    @Autowired JdbcTemplate jdbc;

    private AuthenticatedContext administratorContext;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        var pendingAdmin = nodes.create(new NodeDtos.CreateRequest(
            PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID, PlatformBootstrap.PLATFORM_NODE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID, "Secret test administrator " + UUID.randomUUID(), null));
        var admin = nodes.activatePending(pendingAdmin.id(), pendingAdmin.revision());
        roleRelations.createMembership(admin.id(), PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
            admin.id(), null);
        administratorContext = new AuthenticatedContext(null, null, admin.id(), Map.of());
        jdbc.update("DELETE FROM fw_secret_material");
        jdbc.update("DELETE FROM fw_secret_ref");
    }

    @Test
    void registerPutMaterialAndResolveStayOpaqueOnGateMetadata() {
        String providerRef = "managed://" + HANDLE;
        var registered = secrets.register(HANDLE, "INTEGRATION", "MANAGED", providerRef,
            "demo.app", "demo connection secret", administratorContext);
        assertThat(registered.secretRef()).isEqualTo(HANDLE);
        assertThat(registered.hasMaterial()).isFalse();
        assertThat(registered.ownerAppCode()).isEqualTo("demo.app");
        assertThat(registered.providerRef()).isEqualTo(providerRef);

        var withMaterial = secrets.putMaterial(HANDLE, "super-secret-token", administratorContext);
        assertThat(withMaterial.hasMaterial()).isTrue();
        assertThat(withMaterial.providerRef()).isEqualTo(providerRef);

        assertThat(secrets.resolvePlaintext(HANDLE)).isEqualTo("super-secret-token");
        secrets.assertUsableByOwnerApp(HANDLE, "demo.app");
        assertThatThrownBy(() -> secrets.assertUsableByOwnerApp(HANDLE, "other.app"))
            .isInstanceOf(ResponseStatusException.class);

        var listed = secrets.list("INTEGRATION", null, 10, administratorContext);
        assertThat(listed.items()).hasSize(1);
        assertThat(listed.items().get(0).hasMaterial()).isTrue();

        var registeredAction = gate.find(NodeCodes.SECRET_REF_REGISTER);
        assertThat(registeredAction).isNotNull();
        assertThat(registeredAction.nodeId()).isEqualTo(PlatformBootstrap.SECRET_NODE_ID);
        assertThat(NodeCodes.secretAdministrationActionIds()).contains(
            NodeCodes.SECRET_REF_REGISTER, NodeCodes.SECRET_MATERIAL_PUT);
        assertThat(serviceRegistry.isRegistered(
            SecretMaterialAccessConfiguration.SERVICE_ID,
            SecretMaterialAccessConfiguration.CONTRACT_VERSION)).isTrue();

        Integer cipherRows = jdbc.queryForObject(
            "SELECT count(*) FROM fw_secret_material WHERE ref_id = ?", Integer.class, HANDLE);
        assertThat(cipherRows).isEqualTo(1);
        String cipher = jdbc.queryForObject(
            "SELECT cipher_b64 FROM fw_secret_material WHERE ref_id = ?", String.class, HANDLE);
        assertThat(cipher).doesNotContain("super-secret-token");
    }
}
