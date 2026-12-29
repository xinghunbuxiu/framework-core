package io.framework.core.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CapabilityPackCatalogTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void incompletePackExposesNoActions() {
        List<GateRegistry.RegisteredEntry> active =
                List.of(entry("organization.unit.list", true), entry("payment.order.accept", true));

        CapabilityPackCatalog.PackProjection dining =
                CapabilityPackCatalog.project(CapabilityPackCatalog.require("pack.dining"), active);

        assertThat(dining.complete()).isFalse();
        assertThat(dining.missingCapabilities()).containsExactly("device", "event", "secret");
        assertThat(dining.actions()).isEmpty();
        assertThat(dining.requestableActions()).isEmpty();
    }

    @Test
    void completePackListsActionsAndRequestableSubset() {
        List<GateRegistry.RegisteredEntry> active =
                List.of(
                        entry("organization.unit.list", true),
                        entry("device.status.read", true),
                        entry("event.topic.publish", false),
                        entry("secret.ref.get", false));

        CapabilityPackCatalog.PackProjection kms =
                CapabilityPackCatalog.project(CapabilityPackCatalog.require("pack.kms"), active);

        assertThat(kms.complete()).isTrue();
        assertThat(kms.missingCapabilities()).isEmpty();
        assertThat(kms.actions())
                .containsExactly(
                        "device.status.read", "event.topic.publish", "organization.unit.list");
        assertThat(kms.requestableActions())
                .containsExactly("device.status.read", "organization.unit.list");
    }

    @Test
    void unknownPackIsRejected() {
        assertThat(CapabilityPackCatalog.find("pack.unknown")).isEmpty();
        assertThatThrownBy(() -> CapabilityPackCatalog.require("pack.unknown"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown capability pack");
    }

    @Test
    void capabilitySegmentIsStrict() {
        assertThat(CapabilityPackCatalog.capabilityOf("payment.order.accept")).isEqualTo("payment");
        assertThatThrownBy(() -> CapabilityPackCatalog.capabilityOf("noprefix"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private GateRegistry.RegisteredEntry entry(String action, boolean appRequestable) {
        var schema = mapper.createObjectNode().put("type", "object");
        NodeManifest.Requirement service =
                appRequestable
                        ? NodeManifest.Requirement.REQUIRED
                        : NodeManifest.Requirement.NOT_REQUIRED;
        NodeManifest.Requirement human =
                appRequestable
                        ? NodeManifest.Requirement.NOT_REQUIRED
                        : NodeManifest.Requirement.REQUIRED;
        NodeManifest.Entry declaration =
                new NodeManifest.Entry(
                        action,
                        NodeManifest.Exposure.EXTERNAL,
                        service,
                        human,
                        NodeManifest.Requirement.REQUIRED,
                        schema,
                        schema);
        NodeHandler handler = (input, context) -> mapper.createObjectNode();
        return new GateRegistry.RegisteredEntry(
                UUID.randomUUID(), "APP.sample", declaration, handler);
    }
}
