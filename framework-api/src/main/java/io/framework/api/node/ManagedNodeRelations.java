package io.framework.api.node;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Platform-validated materialization of NodeType-declared, platform-managed relations. */
public interface ManagedNodeRelations {
    record CreateRequest(
            UUID sourceNodeId,
            String relationType,
            UUID targetNodeId,
            UUID declaredByNodeId,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            JsonNode attributes) {}

    record RelationView(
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

    RelationView get(UUID id);

    RelationView materializePlatformOnly(CreateRequest request);

    void revokePlatformManagedIfPresent(UUID id);

    UUID platformNodeId();
}
