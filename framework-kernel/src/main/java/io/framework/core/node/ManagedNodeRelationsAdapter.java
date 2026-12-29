package io.framework.core.node;

import io.framework.api.node.ManagedNodeRelations;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Keeps platform rule enforcement behind the generic plugin Node relation SPI. */
@Component
public final class ManagedNodeRelationsAdapter implements ManagedNodeRelations {
    private final NodeRelationService relations;

    public ManagedNodeRelationsAdapter(NodeRelationService relations) {
        this.relations = relations;
    }

    @Override
    public RelationView get(UUID id) {
        return view(relations.get(id));
    }

    @Override
    public RelationView materializePlatformOnly(CreateRequest request) {
        return view(
                relations.materializePlatformOnly(
                        new NodeRelationDtos.CreateRequest(
                                request.sourceNodeId(),
                                request.relationType(),
                                request.targetNodeId(),
                                request.declaredByNodeId(),
                                request.validFrom(),
                                request.validUntil(),
                                request.attributes())));
    }

    @Override
    public void revokePlatformManagedIfPresent(UUID id) {
        relations.revokePlatformManagedIfPresent(id);
    }

    @Override
    public UUID platformNodeId() {
        return PlatformBootstrap.PLATFORM_NODE_ID;
    }

    private static RelationView view(NodeRelationDtos.RelationView row) {
        return new RelationView(
                row.id(),
                row.sourceNodeId(),
                row.relationType(),
                row.targetNodeId(),
                row.declaredByNodeId(),
                row.status(),
                row.effective(),
                row.uniquenessKey(),
                row.attributes(),
                row.validFrom(),
                row.validUntil(),
                row.revision(),
                row.createdAt(),
                row.updatedAt());
    }
}
