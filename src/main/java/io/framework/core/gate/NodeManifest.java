package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;

public record NodeManifest(
    String manifestVersion,
    UUID nodeId,
    String nodeType,
    List<Entry> entries
) {
    public enum Exposure { EXTERNAL, INTERNAL }
    public enum Requirement { REQUIRED, NOT_REQUIRED }

    public record Entry(
        String action,
        Exposure exposure,
        Requirement clientAuthentication,
        Requirement humanAuthentication,
        Requirement authorization,
        JsonNode inputSchema,
        JsonNode outputSchema
    ) {}
}
