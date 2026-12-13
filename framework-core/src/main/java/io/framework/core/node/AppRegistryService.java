package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.UUID;

/**
 * Atomically provisions the Framework-owned identity graph for one external App.
 * The caller must pass the HUMAN administrator check at the Gate boundary.
 */
@Service
public class AppRegistryService {
    private final NodeService nodes;
    private final NodeRelationService relations;
    private final ObjectMapper mapper;

    public AppRegistryService(NodeService nodes, NodeRelationService relations, ObjectMapper mapper) {
        this.nodes = nodes;
        this.relations = relations;
        this.mapper = mapper;
    }

    @Transactional
    public RegistrationView register(String appName, String instanceName, String identityName, String description) {
        requireName(appName, "appName");
        requireName(instanceName, "instanceName");
        requireName(identityName, "identityName");
        if (description != null && description.length() > 1000)
            throw new IllegalArgumentException("description must not exceed 1000 characters");

        UUID platformId = PlatformBootstrap.PLATFORM_NODE_ID;
        NodeDtos.NodeView app = createActiveNode(PlatformBootstrap.APP_TYPE_ID,
            platformId, platformId, appName, description);
        NodeDtos.NodeView instance = createActiveNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID,
            app.id(), app.id(), instanceName, "Runtime instance of " + appName);
        NodeDtos.NodeView identity = createActiveNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
            app.id(), app.id(), identityName, "Service identity for " + appName);

        var empty = mapper.createObjectNode();
        NodeRelationDtos.RelationView appIdentity = relations.createSystem(new NodeRelationDtos.CreateRequest(
            app.id(), "SYS.APP_SERVICE_IDENTITY", identity.id(), platformId,
            null, null, empty.deepCopy()));
        NodeRelationDtos.RelationView instanceApp = relations.createSystem(new NodeRelationDtos.CreateRequest(
            instance.id(), "SYS.INSTANCE_OF_APP", app.id(), platformId,
            null, null, empty.deepCopy()));
        NodeRelationDtos.RelationView instanceIdentity = relations.createSystem(new NodeRelationDtos.CreateRequest(
            instance.id(), "SYS.INSTANCE_USES_IDENTITY", identity.id(), platformId,
            null, null, empty.deepCopy()));

        return new RegistrationView(app.id(), instance.id(), identity.id(),
            app.name(), instance.name(), identity.name(),
            List.of(appIdentity.id(), instanceApp.id(), instanceIdentity.id()));
    }

    @Transactional(readOnly = true)
    public NodeDtos.PageView list(int page, int size) {
        return nodes.list(null, PlatformBootstrap.APP_TYPE_ID, null, page, size);
    }

    private NodeDtos.NodeView createActiveNode(UUID typeId, UUID ownerId, UUID parentId,
                                                String name, String description) {
        NodeDtos.NodeView created = nodes.create(
            new NodeDtos.CreateRequest(typeId, ownerId, parentId, name, description));
        return nodes.activatePending(created.id(), created.revision());
    }

    private void requireName(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 200)
            throw new IllegalArgumentException(field + " must contain 1 to 200 characters");
    }

    public record RegistrationView(UUID appNodeId, UUID instanceNodeId, UUID identityNodeId,
                                   String appName, String instanceName, String identityName,
                                   List<UUID> relationIds) {}
}
