package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.UUID;

public final class NodeDtos {
    private NodeDtos() {}

    public record CreateRequest(
            @NotNull UUID typeId,
            @NotNull UUID ownerNodeId,
            @NotNull UUID parentNodeId,
            @NotBlank @Size(max = 200) String name,
            String description,
            JsonNode attributes) {
        public CreateRequest(
                UUID typeId, UUID ownerNodeId, UUID parentNodeId, String name, String description) {
            this(typeId, ownerNodeId, parentNodeId, name, description, null);
        }
    }

    public record UpdateRequest(
            @NotBlank @Size(max = 200) String name,
            String description,
            @NotNull Long expectedRevision) {}

    public record TransitionRequest(@NotNull Long expectedRevision) {}

    public record NodeView(
            UUID id,
            UUID typeId,
            String name,
            String status,
            UUID ownerNodeId,
            UUID parentNodeId,
            String description,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            OffsetDateTime archivedAt,
            String archivedFromStatus) {}

    public record PageView(java.util.List<NodeView> items, int page, int size, long total) {
        public PageView {
            items = java.util.List.copyOf(items);
        }
    }
}
