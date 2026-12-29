package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeStatus;
import io.framework.api.security.FrameworkBuiltInServices;
import io.framework.core.authorization.PlatformAdministratorGuard;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class NodeService {
    private final NodeRepository repository;
    private final NodeAttrRepository attributes;
    private final NodeTypeRepository types;
    private final NodeSchemaValidator schemaValidator;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher events;
    private final PlatformRoleCatalogRepository platformRoleCatalog;
    private final PlatformAdministratorGuard administratorGuard;

    public NodeService(
            NodeRepository repository,
            NodeAttrRepository attributes,
            NodeTypeRepository types,
            NodeSchemaValidator schemaValidator,
            ObjectMapper objectMapper,
            ApplicationEventPublisher events,
            PlatformRoleCatalogRepository platformRoleCatalog,
            PlatformAdministratorGuard administratorGuard) {
        this.repository = repository;
        this.attributes = attributes;
        this.types = types;
        this.schemaValidator = schemaValidator;
        this.objectMapper = objectMapper;
        this.events = events;
        this.platformRoleCatalog = platformRoleCatalog;
        this.administratorGuard = administratorGuard;
    }

    @Transactional
    public NodeDtos.NodeView create(NodeDtos.CreateRequest request) {
        return createWithIdentity(UUID.randomUUID(), request);
    }

    @Transactional
    NodeDtos.NodeView createPlatformManaged(UUID id, NodeDtos.CreateRequest request) {
        if (id == null)
            throw new IllegalArgumentException("Platform-managed Node identity is required");
        if (repository.identityExists(id))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Platform-managed Node identity already exists");
        return createWithIdentity(id, request);
    }

    private NodeDtos.NodeView createWithIdentity(UUID id, NodeDtos.CreateRequest request) {
        var type =
                types.findForShare(request.typeId())
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.UNPROCESSABLE_ENTITY,
                                                "NodeType is not active"));
        if (!NodeTypeStatus.ACTIVE.matches(type.status()))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "NodeType is not active");
        lockActiveOwnerAndParent(request.ownerNodeId(), request.parentNodeId());
        JsonNode initialAttributes =
                request.attributes() == null
                        ? objectMapper.createObjectNode()
                        : request.attributes();
        if (!initialAttributes.isObject())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Node attributes must be a JSON object");
        schemaValidator.validate(type.attributesSchema(), initialAttributes);
        assertUniqueAppCode(request.typeId(), id, initialAttributes);
        String attributes;
        try {
            attributes = objectMapper.writeValueAsString(initialAttributes);
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot serialize Node attributes", e);
        }
        repository.insert(id, request, attributes);
        return repository.find(id).orElseThrow();
    }

    private void assertUniqueAppCode(UUID typeId, UUID nodeId, JsonNode attributes) {
        if (!PlatformBootstrap.APP_TYPE_ID.equals(typeId)) return;
        JsonNode code = attributes.get("appCode");
        if (code == null || !code.isTextual()) return;
        String appCode = code.asText().trim();
        if (appCode.isEmpty()) return;
        if (repository.appCodeTaken(appCode, nodeId))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "attributes.appCode already in use");
    }

    private void lockActiveOwnerAndParent(UUID ownerNodeId, UUID parentNodeId) {
        var ids =
                java.util.stream.Stream.of(ownerNodeId, parentNodeId).distinct().sorted().toList();
        var locked = new java.util.HashMap<UUID, NodeDtos.NodeView>();
        for (UUID id : ids) {
            var node =
                    repository
                            .findForShare(id)
                            .orElseThrow(
                                    () ->
                                            new ResponseStatusException(
                                                    HttpStatus.UNPROCESSABLE_ENTITY,
                                                    "Owner or Parent Node is not active"));
            locked.put(id, node);
        }
        if (!NodeStatus.ACTIVE.matches(locked.get(ownerNodeId).status()))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "Owner Node is not active");
        if (!NodeStatus.ACTIVE.matches(locked.get(parentNodeId).status()))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "Parent Node is not active");
    }

    @Transactional(readOnly = true)
    public NodeDtos.NodeView get(UUID id) {
        return repository
                .find(id)
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Node not found"));
    }

    @Transactional
    public NodeDtos.NodeView activatePending(UUID id, long expectedRevision) {
        var current =
                repository
                        .findForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Node not found"));
        if (!NodeStatus.PENDING.matches(current.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only pending Nodes can be activated");
        if (current.revision() != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Node revision conflict");
        var type =
                types.findForShare(current.typeId())
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.UNPROCESSABLE_ENTITY,
                                                "NodeType is not active"));
        if (!NodeTypeStatus.ACTIVE.matches(type.status()))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "NodeType is not active");
        lockActiveOwnerAndParent(current.ownerNodeId(), current.parentNodeId());
        requireAppCodeWhenActivatingApp(current);
        if (repository.activatePending(id, expectedRevision) != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Node revision conflict");
        return get(id);
    }

    /** ADR-0161：激活 SYS/APP 前必须具备合法唯一 attributes.appCode（存量靠 attr 补齐）。 */
    private void requireAppCodeWhenActivatingApp(NodeDtos.NodeView current) {
        if (!PlatformBootstrap.APP_TYPE_ID.equals(current.typeId())) return;
        JsonNode attrs =
                attributes
                        .find(current.id())
                        .map(NodeAttrDtos.NodeAttrView::attributes)
                        .orElse(null);
        JsonNode code = attrs == null ? null : attrs.get("appCode");
        if (code == null || !code.isTextual() || code.asText().isBlank())
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "APP Node requires attributes.appCode before activation");
        String appCode = code.asText().trim();
        if (repository.appCodeTaken(appCode, current.id()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "attributes.appCode already in use");
    }

    @Transactional
    public NodeDtos.NodeView update(UUID id, NodeDtos.UpdateRequest request) {
        assertNotReservedForMutation(id, "updated");
        if (repository.update(id, request) == 0) {
            if (repository.find(id).isEmpty())
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Node not found");
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Node revision conflict");
        }
        return get(id);
    }

    @Transactional
    public void delete(UUID id, long expectedRevision) {
        var existing =
                repository
                        .find(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Node not found"));
        lockAdministratorGuardIfHuman(existing);
        var current =
                repository
                        .findForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Node not found"));
        assertNotReservedForMutation(id, "deleted");
        assertNotAdministratorIdentity(existing);
        if (NodeStatus.ARCHIVED.matches(current.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Archived Nodes cannot be tombstoned");
        if (repository.hasLiveDependents(id))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Node still has live dependents");
        if (repository.tombstone(id, expectedRevision) == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Node revision conflict");
        }
    }

    @Transactional
    public NodeDtos.NodeView archive(UUID id, long expectedRevision) {
        var existing =
                repository
                        .find(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Node not found"));
        lockAdministratorGuardIfHuman(existing);
        var current =
                repository
                        .findForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Node not found"));
        if (FrameworkBuiltInServices.isReservedNode(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Framework built-in service Node cannot be archived");
        assertNotAdministratorIdentity(existing);
        if (PlatformBootstrap.PLATFORM_NODE_ID.equals(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Platform root Node cannot be archived");
        if (PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID.equals(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Reserved platform security Nodes cannot be archived");
        if (PlatformBootstrap.AUTH_NODE_ID.equals(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Framework Authorization Node cannot be archived");
        if (PlatformBootstrap.PLUGIN_NODE_ID.equals(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Framework Plugin Administration Node cannot be archived");
        if (PlatformBootstrap.SECRET_NODE_ID.equals(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Framework Secret Center Node cannot be archived");
        if (platformRoleCatalog.containsNode(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Catalog-managed platform role Node cannot be archived");
        if (NodeStatus.ARCHIVED.matches(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Node is already archived");
        if (repository.hasActiveDependents(id))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Node has active dependents; archive dependents first");
        if (repository.archive(id, expectedRevision) == 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Node revision conflict or lifecycle state is not archivable");
        events.publishEvent(new NodeArchivedEvent(id));
        return get(id);
    }

    private void lockAdministratorGuardIfHuman(NodeDtos.NodeView node) {
        if (PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(node.typeId()))
            administratorGuard.lockPlatformAdministratorRole();
    }

    private void assertNotAdministratorIdentity(NodeDtos.NodeView node) {
        if (PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(node.typeId())
                && administratorGuard.hasAdministratorMembershipHistory(node.id()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "A HUMAN identity assigned to Platform Administrator cannot be archived or deleted");
    }

    private void assertNotReservedForMutation(UUID id, String operation) {
        if (FrameworkBuiltInServices.isReservedNode(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Framework built-in service Node cannot be " + operation);
        if (PlatformBootstrap.PLATFORM_NODE_ID.equals(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Platform root Node cannot be " + operation);
        if (PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID.equals(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Reserved platform security Node cannot be " + operation);
        if (platformRoleCatalog.containsNode(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Catalog-managed platform role Node cannot be " + operation);
        if (PlatformBootstrap.AUTH_NODE_ID.equals(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Framework Authorization Node cannot be " + operation);
        if (PlatformBootstrap.PLUGIN_NODE_ID.equals(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Framework Plugin Administration Node cannot be " + operation);
        if (PlatformBootstrap.SECRET_NODE_ID.equals(id))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Framework Secret Center Node cannot be " + operation);
    }

    @Transactional(readOnly = true)
    public NodeDtos.PageView list(UUID parentId, UUID typeId, String status, int page, int size) {
        if (page < 0 || size < 1 || size > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        return repository.list(parentId, typeId, status, page, size);
    }
}
