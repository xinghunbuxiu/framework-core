package io.framework.testfixture;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;

/**
 * Harmless echo-only fixture. Package and install it only in an isolated test environment.
 */
public final class FrameworkTestPluginProvider implements FrameworkPluginProvider {
    public static final String PLUGIN_ID = "io.framework.test-fixture";
    public static final String ACTION_ID = "framework.test.echo";

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        Objects.requireNonNull(context, "context");
        return java.util.List.of(new NodeContribution("diagnostic", Map.of(
            ACTION_ID, this::echo
        )));
    }

    private JsonNode echo(JsonNode input, io.framework.api.security.AuthenticatedContext context) {
        String message = input.path("message").asText();
        return JsonNodeFactory.instance.objectNode()
            .put("ok", true)
            .put("echo", message);
    }
}
