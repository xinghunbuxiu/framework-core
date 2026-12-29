package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.UUID;

public final class NodeTypeDtos {
    private NodeTypeDtos() {}

    public record CreateRequest(
            @NotBlank
                    @Pattern(regexp = "^APP\\.[a-z0-9][a-z0-9_-]*(\\.[a-z0-9][a-z0-9_-]*)*$")
                    @Size(max = 160)
                    String namespace,
            @NotBlank @Pattern(regexp = "^[A-Z][A-Z0-9_]{0,119}$") String code,
            @NotBlank @Size(max = 200) String name,
            @NotNull UUID registeredByNodeId,
            JsonNode attributesSchema,
            JsonNode relationRules,
            JsonNode lifecycleRules,
            JsonNode parentRules,
            String description) {}

    public record UpdateRequest(
            @NotBlank @Size(max = 200) String name,
            JsonNode attributesSchema,
            JsonNode relationRules,
            JsonNode lifecycleRules,
            JsonNode parentRules,
            String description,
            @NotNull Long expectedRevision) {}

    public record NodeTypeView(
            UUID id,
            String namespace,
            String code,
            String name,
            UUID registeredByNodeId,
            String status,
            int schemaVersion,
            JsonNode attributesSchema,
            JsonNode relationRules,
            JsonNode lifecycleRules,
            JsonNode parentRules,
            String description,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    public record PageView(java.util.List<NodeTypeView> items, int page, int size, long total) {
        public PageView {
            items = java.util.List.copyOf(items);
        }
    }
}
