package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.node.NodeStatus;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class NodeAttrService {
    private final NodeAttrRepository attributes;
    private final NodeRepository nodes;
    private final NodeTypeRepository types;
    private final NodeSchemaValidator schemaValidator;
    private final ObjectMapper objectMapper;

    public NodeAttrService(
            NodeAttrRepository attributes,
            NodeRepository nodes,
            NodeTypeRepository types,
            NodeSchemaValidator schemaValidator,
            ObjectMapper objectMapper) {
        this.attributes = attributes;
        this.nodes = nodes;
        this.types = types;
        this.schemaValidator = schemaValidator;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public NodeAttrDtos.NodeAttrView get(UUID nodeId) {
        nodes.find(nodeId)
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Node not found"));
        return attributes
                .find(nodeId)
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "NodeAttr row is missing for Node " + nodeId));
    }

    @Transactional
    public NodeAttrDtos.NodeAttrView replace(UUID nodeId, NodeAttrDtos.ReplaceRequest request) {
        requireObject(request.attributes(), "attributes");
        return save(nodeId, request.attributes(), request.expectedVersion());
    }

    @Transactional
    public NodeAttrDtos.NodeAttrView patch(UUID nodeId, NodeAttrDtos.PatchRequest request) {
        requireObject(request.patch(), "patch");
        NodeAttrDtos.NodeAttrView current = get(nodeId);
        JsonNode merged = merge(current.attributes(), request.patch());
        return save(nodeId, merged, request.expectedVersion());
    }

    @Transactional
    public NodeAttrDtos.NodeAttrView clear(UUID nodeId, long expectedVersion) {
        return save(nodeId, objectMapper.createObjectNode(), expectedVersion);
    }

    @Transactional(readOnly = true)
    public NodeAttrDtos.BatchView batchGet(List<UUID> requestedIds) {
        if (requestedIds == null || requestedIds.isEmpty() || requestedIds.size() > 200)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Batch nodeIds must contain 1 to 200 entries");
        List<UUID> ids = List.copyOf(new LinkedHashSet<>(requestedIds));
        for (UUID id : ids) {
            if (!attributes.liveNodeExists(id))
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Node not found: " + id);
        }
        List<NodeAttrDtos.NodeAttrView> items = attributes.findByNodeIds(ids);
        if (items.size() != ids.size())
            throw new IllegalStateException("NodeAttr row is missing for one or more Nodes");
        return new NodeAttrDtos.BatchView(items);
    }

    private NodeAttrDtos.NodeAttrView save(UUID nodeId, JsonNode value, long expectedVersion) {
        // Serialize attribute changes with activation/archive so appCode cannot change across
        // the PENDING -> ACTIVE boundary after the activation check has completed.
        var node =
                nodes.findForUpdate(nodeId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Node not found"));
        if (NodeStatus.ARCHIVED.matches(node.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Archived Node attributes are read-only");
        assertStableAppCode(node, value);
        var type =
                types.findForShare(node.typeId())
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "NodeType is missing for Node " + nodeId));
        schemaValidator.validate(type.attributesSchema(), value);
        assertUniqueAppCode(node.typeId(), nodeId, value);
        String json;
        try {
            json = objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot serialize Node attributes", e);
        }
        if (attributes.replace(nodeId, json, expectedVersion) == 0) {
            if (attributes.find(nodeId).isEmpty())
                throw new IllegalStateException("NodeAttr row is missing for Node " + nodeId);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "NodeAttr version conflict");
        }
        return get(nodeId);
    }

    /**
     * appCode 是 CallerApp 和所有 App 私有数据的稳定租户键。APP 一旦离开 PENDING， 普通属性写入不得清空或重绑该键；改码只能由未来的显式租户迁移流程完成。
     */
    private void assertStableAppCode(NodeDtos.NodeView node, JsonNode proposed) {
        if (!PlatformBootstrap.APP_TYPE_ID.equals(node.typeId())
                || NodeStatus.PENDING.matches(node.status())) return;
        String currentCode =
                attributes
                        .find(node.id())
                        .map(NodeAttrDtos.NodeAttrView::attributes)
                        .map(NodeAttrService::appCode)
                        .orElse(null);
        String proposedCode = appCode(proposed);
        if (currentCode == null || !currentCode.equals(proposedCode))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Activated APP attributes.appCode is immutable");
    }

    private static String appCode(JsonNode value) {
        if (value == null || !value.isObject()) return null;
        JsonNode code = value.get("appCode");
        if (code == null || !code.isTextual() || code.asText().isBlank()) return null;
        return code.asText().trim();
    }

    private JsonNode merge(JsonNode target, JsonNode patch) {
        ObjectNode result =
                target != null && target.isObject()
                        ? ((ObjectNode) target.deepCopy())
                        : objectMapper.createObjectNode();
        patch.fields()
                .forEachRemaining(
                        entry -> {
                            String key = entry.getKey();
                            JsonNode patchValue = entry.getValue();
                            if (patchValue.isNull()) {
                                result.remove(key);
                            } else if (patchValue.isObject()) {
                                result.set(key, merge(result.get(key), patchValue));
                            } else {
                                result.set(key, patchValue.deepCopy());
                            }
                        });
        return result;
    }

    private void requireObject(JsonNode value, String field) {
        if (value == null || !value.isObject())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, field + " must be a JSON object");
    }

    /** ADR-0161：SYS/APP 写 attributes 时校验 appCode 唯一；允许先空后补（激活时再强制）。 */
    private void assertUniqueAppCode(UUID typeId, UUID nodeId, JsonNode attributes) {
        if (!PlatformBootstrap.APP_TYPE_ID.equals(typeId)) return;
        JsonNode code = attributes.get("appCode");
        if (code == null || !code.isTextual()) return;
        String appCode = code.asText().trim();
        if (appCode.isEmpty()) return;
        if (nodes.appCodeTaken(appCode, nodeId))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "attributes.appCode already in use");
    }
}
