package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class NodeAttrDtos {
    private NodeAttrDtos() {}

    public record ReplaceRequest(@NotNull JsonNode attributes, @NotNull Long expectedVersion) {}

    public record PatchRequest(@NotNull JsonNode patch, @NotNull Long expectedVersion) {}

    public record BatchGetRequest(@NotNull List<@NotNull UUID> nodeIds) {
        public BatchGetRequest {
            nodeIds = nodeIds == null ? null : List.copyOf(nodeIds);
        }
    }

    public record NodeAttrView(
            UUID nodeId, JsonNode attributes, long version, OffsetDateTime updatedAt) {}

    public record BatchView(List<NodeAttrView> items) {
        public BatchView {
            items = List.copyOf(items);
        }
    }
}
