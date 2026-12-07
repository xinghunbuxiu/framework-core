package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.UUID;

@Service
public class NodeService {
    private final NodeRepository repository;
    private final NodeTypeRepository types;
    private final NodeSchemaValidator schemaValidator;
    private final ObjectMapper objectMapper;

    public NodeService(NodeRepository repository, NodeTypeRepository types,
                       NodeSchemaValidator schemaValidator, ObjectMapper objectMapper) {
        this.repository = repository;
        this.types = types;
        this.schemaValidator = schemaValidator;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public NodeDtos.NodeView create(NodeDtos.CreateRequest request) {
        var type = types.findForShare(request.typeId()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "NodeType is not active"));
        if (!"ACTIVE".equals(type.status()))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "NodeType is not active");
        if (!repository.activeNodeExists(request.ownerNodeId()))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Owner Node is not active");
        if (!repository.activeNodeExists(request.parentNodeId()))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Parent Node is not active");
        JsonNode initialAttributes = request.attributes() == null
            ? objectMapper.createObjectNode() : request.attributes();
        if (!initialAttributes.isObject())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Node attributes must be a JSON object");
        schemaValidator.validate(type.attributesSchema(), initialAttributes);
        String attributes;
        try { attributes = objectMapper.writeValueAsString(initialAttributes); }
        catch (Exception e) { throw new IllegalArgumentException("Cannot serialize Node attributes", e); }
        UUID id = UUID.randomUUID();
        repository.insert(id, request, attributes);
        return repository.find(id).orElseThrow();
    }

    @Transactional(readOnly = true)
    public NodeDtos.NodeView get(UUID id) {
        return repository.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Node not found"));
    }

    @Transactional
    public NodeDtos.NodeView update(UUID id, NodeDtos.UpdateRequest request) {
        if (repository.update(id, request) == 0) {
            if (repository.find(id).isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Node not found");
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Node revision conflict");
        }
        return get(id);
    }

    @Transactional
    public void delete(UUID id, long expectedRevision) {
        if (repository.find(id).isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Node not found");
        if (repository.hasLiveDependents(id)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Node still has live dependents");
        if (repository.tombstone(id, expectedRevision) == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Node revision conflict");
        }
    }

    @Transactional(readOnly = true)
    public NodeDtos.PageView list(UUID parentId, UUID typeId, String status, int page, int size) {
        if (page < 0 || size < 1 || size > 200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        return repository.list(parentId, typeId, status, page, size);
    }
}