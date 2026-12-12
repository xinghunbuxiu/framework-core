package io.framework.mcp.gate;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

public record ActionCatalog(int schemaVersion, List<ActionDescriptor> actions) {
    public record ActionDescriptor(
        String action,
        JsonNode inputSchema,
        JsonNode outputSchema,
        boolean requiresService,
        boolean requiresHuman
    ) {}
}
