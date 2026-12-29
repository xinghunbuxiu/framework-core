package io.framework.core.authorization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppManifestSnapshot;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.core.gate.GateRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DevSandboxAppManifestResolverTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void openModeGrantsSubmitAndAllExternalActions() {
        GateRegistry gate = mock(GateRegistry.class);
        when(gate.externalEntries())
                .thenReturn(List.of(entry("sample.read"), entry("sample.write")));

        DevSandboxAppManifestResolver resolver = DevSandboxAppManifestResolver.open(gate);
        UUID appId = UUID.randomUUID();
        Optional<AppManifestSnapshot> snapshot = resolver.resolveCurrent(appId);

        assertThat(snapshot).isPresent();
        assertThat(snapshot.get().version())
                .isEqualTo(DevSandboxAppManifestResolver.SANDBOX_VERSION);
        assertThat(snapshot.get().sha256()).isEqualTo(DevSandboxAppManifestResolver.SANDBOX_HASH);
        assertThat(snapshot.get().permissions())
                .containsExactlyInAnyOrder(
                        DevSandboxAppManifestResolver.ACTION_APP_REQUEST_SUBMIT,
                        "sample.read",
                        "sample.write");
    }

    @Test
    void fileModeIsolatesPermissionsPerApp(@TempDir Path dir) throws Exception {
        UUID appA = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID appB = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID unknown = UUID.randomUUID();
        Path file = dir.resolve("manifests.json");
        Files.writeString(
                file,
                """
            {
              "apps": {
                "%s": {
                  "manifestVersion": "a-1",
                  "manifestHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                  "permissions": ["payment.charge.create"]
                },
                "%s": {
                  "manifestVersion": "b-1",
                  "manifestHash": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                  "includeAllExternalActions": true,
                  "permissions": ["device.status.read"]
                }
              }
            }
            """
                        .formatted(appA, appB));

        GateRegistry gate = mock(GateRegistry.class);
        when(gate.externalEntries())
                .thenReturn(List.of(entry("device.status.read"), entry("extra.action")));

        DevSandboxAppManifestResolver resolver =
                DevSandboxAppManifestResolver.fromManifestFile(gate, file.toString());

        AppManifestSnapshot a = resolver.resolveCurrent(appA).orElseThrow();
        assertThat(a.version()).isEqualTo("a-1");
        assertThat(a.permissions())
                .containsExactlyInAnyOrder(
                        DevSandboxAppManifestResolver.ACTION_APP_REQUEST_SUBMIT,
                        "payment.charge.create");

        AppManifestSnapshot b = resolver.resolveCurrent(appB).orElseThrow();
        assertThat(b.version()).isEqualTo("b-1");
        assertThat(b.permissions())
                .contains(
                        DevSandboxAppManifestResolver.ACTION_APP_REQUEST_SUBMIT,
                        "device.status.read",
                        "extra.action");

        assertThat(resolver.resolveCurrent(unknown)).isEmpty();
    }

    @Test
    void emptyAppsFileIsRejected(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("empty.json");
        Files.writeString(file, "{\"apps\":{}}");
        GateRegistry gate = mock(GateRegistry.class);
        assertThatThrownBy(
                        () -> DevSandboxAppManifestResolver.fromManifestFile(gate, file.toString()))
                .isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("no apps");
    }

    @Test
    void nullAppNodeIdIsEmpty() {
        GateRegistry gate = mock(GateRegistry.class);
        assertThat(DevSandboxAppManifestResolver.open(gate).resolveCurrent(null)).isEmpty();
    }

    private GateRegistry.RegisteredEntry entry(String action) {
        var schema = mapper.createObjectNode().put("type", "object");
        NodeManifest.Entry declaration =
                new NodeManifest.Entry(
                        action,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        schema,
                        schema);
        NodeHandler handler = (input, context) -> mapper.createObjectNode();
        return new GateRegistry.RegisteredEntry(
                UUID.randomUUID(), "APP.sample", declaration, handler);
    }
}
