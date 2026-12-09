package io.framework.core.plugin;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManifestBoundPluginContextTest {
    private static final String DECLARED_SERVICE = "framework.identity.read";

    @Test
    void permitsOnlyManifestDeclaredServiceIds() {
        AtomicInteger calls = new AtomicInteger();
        PluginContext reader = new PluginContext() {
            @Override public <T> T service(String serviceId, Class<T> contract) { return null; }
            @Override public Map<String, String> configuration() { return Map.of("source", "host"); }
        };
        PluginContext delegate = new PluginContext() {
            @Override public <T> T service(String serviceId, Class<T> contract) {
                calls.incrementAndGet();
                return contract.cast(reader);
            }
            @Override public Map<String, String> configuration() { return Map.of(); }
        };
        PluginContext context = new ManifestBoundPluginContext(delegate, manifest());

        assertThat(context.service(DECLARED_SERVICE, PluginContext.class).configuration()).containsEntry("source", "host");
        assertThat(calls).hasValue(1);
        assertThatThrownBy(() -> context.service("framework.identity.write", PluginContext.class))
            .isInstanceOf(ManifestBoundPluginContext.PluginServiceAccessDeniedException.class)
            .hasMessageContaining("does not declare");
        assertThat(calls).hasValue(1);
    }

    @Test
    void deniesDeclaredServiceWhenHostDoesNotGrantOrRegisterIt() {
        PluginContext delegate = new PluginContext() {
            @Override public <T> T service(String serviceId, Class<T> contract) { return null; }
            @Override public Map<String, String> configuration() { return Map.of(); }
        };
        PluginContext context = new ManifestBoundPluginContext(delegate, manifest());

        assertThatThrownBy(() -> context.service(DECLARED_SERVICE, PluginContext.class))
            .isInstanceOf(ManifestBoundPluginContext.PluginServiceAccessDeniedException.class)
            .hasMessageContaining("not granted or registered");
    }

    @Test
    void rejectsNonFrameworkServiceContractTypes() {
        PluginContext delegate = new PluginContext() {
            @Override public <T> T service(String serviceId, Class<T> contract) {
                throw new AssertionError("Delegate must not be called");
            }
            @Override public Map<String, String> configuration() { return Map.of(); }
        };
        PluginContext context = new ManifestBoundPluginContext(delegate, manifest());

        assertThatThrownBy(() -> context.service(DECLARED_SERVICE, Runnable.class))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("framework-api");
    }

    private PluginManifest manifest() {
        var schema = JsonNodeFactory.instance.objectNode().put("type", "object");
        var entry = new NodeManifest.Entry("identity.read", NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.NOT_REQUIRED,
            NodeManifest.Requirement.NOT_REQUIRED, schema, schema);
        var contribution = new PluginManifest.NodeContributionDescriptor(
            "identity", "APP.example/IDENTITY", List.of(entry));
        return new PluginManifest(2, "io.example.context", "1.0.0",
            new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"),
            List.of(), List.of(new PluginManifest.ServiceRequirement(DECLARED_SERVICE, "1.0.0")),
            List.of(contribution));
    }
}
