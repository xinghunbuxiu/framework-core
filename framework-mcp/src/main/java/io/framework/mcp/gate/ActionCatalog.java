package io.framework.mcp.gate;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/** Gate catalog schemaVersion 2 (ADR-0111). */
public record ActionCatalog(
        int schemaVersion, List<ActionDescriptor> actions, List<PackDescriptor> packs) {
    public ActionCatalog {
        actions = List.copyOf(actions);
        packs = List.copyOf(packs);
    }

    public record ActionDescriptor(
            String action,
            String capability,
            String nodeType,
            JsonNode inputSchema,
            JsonNode outputSchema,
            boolean requiresService,
            boolean requiresHuman) {}

    public record PackDescriptor(
            String id,
            List<String> capabilities,
            boolean complete,
            List<String> missingCapabilities,
            List<String> actions) {
        public PackDescriptor {
            capabilities = List.copyOf(capabilities);
            missingCapabilities = List.copyOf(missingCapabilities);
            actions = List.copyOf(actions);
        }
    }
}
