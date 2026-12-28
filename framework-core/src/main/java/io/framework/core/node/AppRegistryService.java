package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Atomically provisions the Framework-owned identity graph for one external App.
 * The caller must pass the HUMAN administrator check at the Gate boundary.
 */
@Service
public class AppRegistryService {
    private static final Pattern APP_CODE = Pattern.compile(
        "^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    private final NodeService nodes;
    private final NodeRelationService relations;
    private final ObjectMapper mapper;

    public AppRegistryService(NodeService nodes, NodeRelationService relations, ObjectMapper mapper) {
        this.nodes = nodes;
        this.relations = relations;
        this.mapper = mapper;
    }

    @Transactional
    public RegistrationView register(
        String appCode, String appName, String instanceName, String identityName, String description
    ) {
        String code = requireAppCode(appCode);
        String resolvedAppName = requireName(appName, "appName");
        String resolvedInstanceName = requireName(instanceName, "instanceName");
        String resolvedIdentityName = requireName(identityName, "identityName");
        if (description != null && description.length() > 1000)
            throw new IllegalArgumentException("description must not exceed 1000 characters");

        UUID platformId = PlatformBootstrap.PLATFORM_NODE_ID;
        JsonNode appAttrs = mapper.createObjectNode().put("appCode", code);
        NodeDtos.NodeView app = createActiveNode(PlatformBootstrap.APP_TYPE_ID,
            platformId, platformId, resolvedAppName, description, appAttrs);
        NodeDtos.NodeView instance = createActiveNode(PlatformBootstrap.APP_INSTANCE_TYPE_ID,
            app.id(), app.id(), resolvedInstanceName, "Runtime instance of " + resolvedAppName, null);
        NodeDtos.NodeView identity = createActiveNode(PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
            app.id(), app.id(), resolvedIdentityName, "Service identity for " + resolvedAppName, null);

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
            code, app.name(), instance.name(), identity.name(),
            List.of(appIdentity.id(), instanceApp.id(), instanceIdentity.id()));
    }

    @Transactional(readOnly = true)
    public NodeDtos.PageView list(int page, int size) {
        return nodes.list(null, PlatformBootstrap.APP_TYPE_ID, null, page, size);
    }

    private NodeDtos.NodeView createActiveNode(
        UUID typeId, UUID ownerId, UUID parentId, String name, String description, JsonNode attributes
    ) {
        NodeDtos.NodeView created = nodes.create(
            new NodeDtos.CreateRequest(typeId, ownerId, parentId, name, description, attributes));
        return nodes.activatePending(created.id(), created.revision());
    }

    private static String requireName(String value, String field) {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException(field + " must contain 1 to 200 characters");
        String normalized = value.trim();
        if (normalized.length() > 200)
            throw new IllegalArgumentException(field + " must contain 1 to 200 characters");
        return normalized;
    }

    private static String requireAppCode(String appCode) {
        if (appCode == null || appCode.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "appCode is required");
        String code = appCode.trim();
        if (code.length() < 3 || code.length() > 128 || !APP_CODE.matcher(code).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "appCode format is invalid");
        return code;
    }

    public record RegistrationView(
        UUID appNodeId, UUID instanceNodeId, UUID identityNodeId,
        String appCode, String appName, String instanceName, String identityName,
        List<UUID> relationIds
    ) {
        public RegistrationView {
            relationIds = List.copyOf(relationIds);
        }
    }
}
