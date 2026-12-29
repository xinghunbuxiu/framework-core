package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class NodeRelationDtos {
    private NodeRelationDtos() {}

    public record CreateRequest(
            @NotNull UUID sourceNodeId,
            @NotBlank @Pattern(regexp = "^[A-Z][A-Z0-9_]{0,119}(\\.[A-Z][A-Z0-9_]{0,119})?$")
                    String relationType,
            @NotNull UUID targetNodeId,
            @NotNull UUID declaredByNodeId,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            @NotNull JsonNode attributes) {}

    public record UpdateRequest(OffsetDateTime validUntil, @NotNull Long expectedRevision) {}

    public record TransitionRequest(@NotNull Long expectedRevision) {}

    public record RelationView(
            UUID id,
            UUID sourceNodeId,
            String relationType,
            UUID targetNodeId,
            UUID declaredByNodeId,
            String status,
            boolean effective,
            JsonNode uniquenessKey,
            JsonNode attributes,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    public record PageView(List<RelationView> items, int page, int size, long total) {
        public PageView {
            items = List.copyOf(items);
        }
    }
}
