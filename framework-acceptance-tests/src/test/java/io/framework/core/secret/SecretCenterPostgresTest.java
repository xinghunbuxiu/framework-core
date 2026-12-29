package io.framework.core.secret;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.app.AppScope;
import io.framework.api.app.CallerApp;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.AuthRoleRelationStore;
import io.framework.core.node.NodeCodes;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.plugin.PluginServiceRegistry;
import io.framework.testing.PostgresTestDatabase;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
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
class SecretCenterPostgresTest {
    private static final String HANDLE = "secret:demo-http-rest";

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_secret_center");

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
        AppScope.clear();
        bootstrap.initialize();
        var pendingAdmin =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Secret test administrator " + UUID.randomUUID(),
                                null));
        var admin = nodes.activatePending(pendingAdmin.id(), pendingAdmin.revision());
        roleRelations.createMembership(
                admin.id(), PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID, admin.id(), null);
        administratorContext = new AuthenticatedContext(null, null, admin.id(), Map.of());
        jdbc.update("DELETE FROM fw_secret_material");
        jdbc.update("DELETE FROM fw_secret_ref");
    }

    @AfterEach
    void tearDown() {
        AppScope.clear();
    }

    @Test
    void registerPutMaterialAndResolveStayOpaqueOnGateMetadata() {
        String providerRef = "managed://" + HANDLE;
        var registered =
                secrets.register(
                        HANDLE,
                        "INTEGRATION",
                        "MANAGED",
                        providerRef,
                        "demo.app",
                        "demo connection secret",
                        administratorContext);
        assertThat(registered.secretRef()).isEqualTo(HANDLE);
        assertThat(registered.hasMaterial()).isFalse();
        assertThat(registered.ownerAppCode()).isEqualTo("demo.app");
        assertThat(registered.providerRef()).isEqualTo(providerRef);

        var withMaterial = secrets.putMaterial(HANDLE, "super-secret-token", administratorContext);
        assertThat(withMaterial.hasMaterial()).isTrue();
        assertThat(withMaterial.providerRef()).isEqualTo(providerRef);

        assertThat(secrets.resolvePlaintextForOwner(HANDLE, "demo.app"))
                .isEqualTo("super-secret-token");
        secrets.assertUsableByOwnerApp(HANDLE, "demo.app");
        assertThatThrownBy(() -> secrets.assertUsableByOwnerApp(HANDLE, "other.app"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        ex -> {
                            ResponseStatusException status = (ResponseStatusException) ex;
                            assertThat(status.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                            assertThat(status.getReason()).isEqualTo("Secret ref not found");
                        });
        assertThatThrownBy(() -> secrets.resolvePlaintextForOwner(HANDLE, "other.app"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        ex ->
                                assertThat(((ResponseStatusException) ex).getStatusCode())
                                        .isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> secrets.resolvePlaintext(HANDLE))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        ex ->
                                assertThat(((ResponseStatusException) ex).getStatusCode())
                                        .isEqualTo(HttpStatus.NOT_FOUND));

        AppScope.enter(new CallerApp(UUID.randomUUID(), "demo.app"));
        assertThat(secrets.resolvePlaintextForOwner(HANDLE, null)).isEqualTo("super-secret-token");
        assertThatThrownBy(() -> secrets.resolvePlaintextForOwner(HANDLE, "other.app"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        ex ->
                                assertThat(((ResponseStatusException) ex).getStatusCode())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));
        AppScope.clear();
        assertThatThrownBy(() -> secrets.assertUsableByOwnerApp("secret:missing", "demo.app"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        ex -> {
                            ResponseStatusException status = (ResponseStatusException) ex;
                            assertThat(status.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                            assertThat(status.getReason()).isEqualTo("Secret ref not found");
                        });

        var listed = secrets.list("INTEGRATION", null, 10, administratorContext);
        assertThat(listed.items()).hasSize(1);
        assertThat(listed.items().get(0).hasMaterial()).isTrue();

        var registeredAction = gate.find(NodeCodes.SECRET_REF_REGISTER);
        assertThat(registeredAction).isNotNull();
        assertThat(registeredAction.nodeId()).isEqualTo(PlatformBootstrap.SECRET_NODE_ID);
        assertThat(NodeCodes.secretAdministrationActionIds())
                .contains(
                        NodeCodes.SECRET_REF_REGISTER, NodeCodes.SECRET_MATERIAL_PUT,
                        NodeCodes.SECRET_MATERIAL_REENCRYPT, NodeCodes.SECRET_KEY_RING_STATUS);
        assertThat(
                        serviceRegistry.isRegistered(
                                SecretMaterialAccessConfiguration.SERVICE_ID,
                                SecretMaterialAccessConfiguration.CONTRACT_VERSION))
                .isTrue();

        Integer cipherRows =
                jdbc.queryForObject(
                        "SELECT count(*) FROM fw_secret_material WHERE ref_id = ?",
                        Integer.class,
                        HANDLE);
        assertThat(cipherRows).isEqualTo(1);
        String cipher =
                jdbc.queryForObject(
                        "SELECT cipher_b64 FROM fw_secret_material WHERE ref_id = ?",
                        String.class,
                        HANDLE);
        assertThat(cipher).doesNotContain("super-secret-token");
        String keyVersion =
                jdbc.queryForObject(
                        "SELECT key_version FROM fw_secret_material WHERE ref_id = ?",
                        String.class,
                        HANDLE);
        assertThat(keyVersion).isEqualTo("v1");
    }

    @Test
    void reencryptMigratesHistoricalKeyVersionAndKeepsPlaintextReadable() {
        String handle = "secret:rotate-legacy";
        secrets.register(
                handle,
                "INTEGRATION",
                "MANAGED",
                "managed://" + handle,
                null,
                "legacy ciphertext",
                administratorContext);

        byte[] keyV0 = new byte[32];
        java.util.Arrays.fill(keyV0, (byte) 0x02);
        SecretMaterialCrypto legacy =
                new SecretMaterialCrypto(SecretMaterialKeyRing.of("v0", keyV0, Map.of()));
        SecretMaterialCrypto.Sealed sealed = legacy.seal("rotate-me-plaintext");
        jdbc.update(
                """
            INSERT INTO fw_secret_material
              (ref_id, cipher_b64, nonce_b64, key_version, content_sha256, byte_length)
            VALUES (?, ?, ?, ?, ?, ?)
            """,
                handle,
                sealed.cipherB64(),
                sealed.nonceB64(),
                sealed.keyVersion(),
                sealed.contentSha256(),
                sealed.byteLength());

        assertThat(secrets.resolvePlaintext(handle)).isEqualTo("rotate-me-plaintext");
        var pending = secrets.keyRingStatus(administratorContext);
        assertThat(pending.activeKeyVersion()).isEqualTo("v1");
        assertThat(pending.knownKeyVersions()).containsExactly("v0", "v1");
        assertThat(pending.materialsPendingReencrypt()).isEqualTo(1);

        var first = secrets.reencryptToActiveKey(administratorContext);
        assertThat(first.scanned()).isEqualTo(1);
        assertThat(first.reencrypted()).isEqualTo(1);
        assertThat(first.failed()).isEqualTo(0);
        assertThat(first.alreadyActive()).isEqualTo(0);

        String keyVersion =
                jdbc.queryForObject(
                        "SELECT key_version FROM fw_secret_material WHERE ref_id = ?",
                        String.class,
                        handle);
        assertThat(keyVersion).isEqualTo("v1");
        assertThat(secrets.resolvePlaintext(handle)).isEqualTo("rotate-me-plaintext");

        var second = secrets.reencryptToActiveKey(administratorContext);
        assertThat(second.reencrypted()).isEqualTo(0);
        assertThat(second.alreadyActive()).isEqualTo(1);
        assertThat(secrets.keyRingStatus(administratorContext).materialsPendingReencrypt())
                .isZero();

        assertThat(gate.find(NodeCodes.SECRET_MATERIAL_REENCRYPT)).isNotNull();
        assertThat(gate.find(NodeCodes.SECRET_KEY_RING_STATUS)).isNotNull();
    }

    @Test
    void unknownStoredKeyVersionFailsClosedOnResolve() {
        String handle = "secret:unknown-version";
        secrets.register(
                handle,
                "OTHER",
                "MANAGED",
                "managed://" + handle,
                null,
                null,
                administratorContext);
        secrets.putMaterial(handle, "still-sealed", administratorContext);
        jdbc.update(
                "UPDATE fw_secret_material SET key_version = ? WHERE ref_id = ?", "v99", handle);
        assertThatThrownBy(() -> secrets.resolvePlaintext(handle))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Unknown secret material keyVersion");
    }
}
