package io.framework.core.node;

/**
 * Test-only access to system relation provisioning.
 *
 * Production callers cannot create system relations through the public
 * NodeRelationService API.
 */
public final class NodeRelationTestFixtures {
    private NodeRelationTestFixtures() {
    }

    public static NodeRelationDtos.RelationView createSystem(
            NodeRelationService relations, NodeRelationDtos.CreateRequest request) {
        return relations.createSystem(request);
    }
}
