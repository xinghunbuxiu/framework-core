package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class NodeTypeService {
    private final NodeTypeRepository repository;
    private final ObjectMapper objectMapper;
    private final NodeSchemaValidator schemaValidator;
    private final NodeRelationRuleValidator relationRuleValidator;
    private final NodeRelationRuleCompatibilityValidator relationRuleCompatibilityValidator;
    private final NodeAttrRepository attributes;

    public NodeTypeService(
            NodeTypeRepository repository,
            ObjectMapper objectMapper,
            NodeSchemaValidator schemaValidator,
            NodeRelationRuleValidator relationRuleValidator,
            NodeRelationRuleCompatibilityValidator relationRuleCompatibilityValidator,
            NodeAttrRepository attributes) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.schemaValidator = schemaValidator;
        this.relationRuleValidator = relationRuleValidator;
        this.relationRuleCompatibilityValidator = relationRuleCompatibilityValidator;
        this.attributes = attributes;
    }

    @Transactional
    public NodeTypeDtos.NodeTypeView create(NodeTypeDtos.CreateRequest request) {
        if (!repository.activeRegistrarExists(request.registeredByNodeId()))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "Registering Node is not active");
        JsonNode attributes =
                valueOrDefault(
                        request.attributesSchema(),
                        "{\"type\":\"object\",\"additionalProperties\":false}");
        JsonNode relations =
                valueOrDefault(request.relationRules(), "{\"schemaVersion\":2,\"outgoing\":[]}");
        JsonNode lifecycle = valueOrDefault(request.lifecycleRules(), "{}");
        JsonNode parent = valueOrDefault(request.parentRules(), "{}");
        requireObject(attributes, "attributesSchema");
        schemaValidator.assertSchema(attributes);
        relationRuleValidator.validate(relations);
        requireObject(lifecycle, "lifecycleRules");
        requireObject(parent, "parentRules");
        UUID id = UUID.randomUUID();
        try {
            repository.insert(
                    id,
                    request,
                    write(attributes),
                    write(relations),
                    write(lifecycle),
                    write(parent));
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "NodeType namespace/code already exists or violates a database rule");
        }
        return get(id);
    }

    @Transactional(readOnly = true)
    public NodeTypeDtos.NodeTypeView get(UUID id) {
        return repository
                .find(id)
                .orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.NOT_FOUND, "NodeType not found"));
    }

    @Transactional
    public NodeTypeDtos.NodeTypeView update(UUID id, NodeTypeDtos.UpdateRequest request) {
        requireObject(request.attributesSchema(), "attributesSchema");
        schemaValidator.assertSchema(request.attributesSchema());
        var currentType =
                repository
                        .findForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "NodeType not found"));
        if (!NodeTypeStatus.ACTIVE.matches(currentType.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "NodeType is retired");
        if (NodeCodes.NAMESPACE_SYS.equals(currentType.namespace()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "System NodeTypes are managed by Framework bootstrap");
        for (var existing : attributes.findByTypeId(id)) {
            try {
                schemaValidator.validate(request.attributesSchema(), existing.attributes());
            } catch (ResponseStatusException invalid) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "New attributesSchema would invalidate existing Node "
                                + existing.nodeId()
                                + " attributes");
            }
        }
        relationRuleValidator.validate(request.relationRules());
        relationRuleCompatibilityValidator.assertCompatible(id, request.relationRules());
        requireObject(request.lifecycleRules(), "lifecycleRules");
        requireObject(request.parentRules(), "parentRules");
        if (repository.update(
                        id,
                        request,
                        write(request.attributesSchema()),
                        write(request.relationRules()),
                        write(request.lifecycleRules()),
                        write(request.parentRules()))
                == 0) {
            if (repository.find(id).isEmpty())
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeType not found");
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "NodeType is retired or revision conflicts");
        }
        return get(id);
    }

    @Transactional
    public void retire(UUID id, long expectedRevision) {
        var current =
                repository
                        .find(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "NodeType not found"));
        if (NodeCodes.NAMESPACE_SYS.equals(current.namespace()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "System NodeTypes cannot be retired through the public service");
        if (repository.retire(id, expectedRevision) == 0) {
            if (repository.find(id).isEmpty())
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeType not found");
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "NodeType is already retired or revision conflicts");
        }
    }

    @Transactional(readOnly = true)
    public NodeTypeDtos.PageView list(String namespace, String status, int page, int size) {
        if (page < 0 || size < 1 || size > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        if (status != null
                && !status.isBlank()
                && !NodeTypeStatus.ACTIVE.matches(status)
                && !NodeTypeStatus.RETIRED.matches(status))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid NodeType status");
        return repository.list(namespace, status, page, size);
    }

    private JsonNode valueOrDefault(JsonNode value, String defaultJson) {
        return value == null ? read(defaultJson) : value;
    }

    private JsonNode read(String value) {
        try {
            return objectMapper.readTree(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void requireObject(JsonNode value, String field) {
        if (value == null || !value.isObject())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, field + " must be a JSON object");
    }

    private String write(JsonNode value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot serialize NodeType JSON", e);
        }
    }
}
