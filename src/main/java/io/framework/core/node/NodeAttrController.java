package io.framework.core.node;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
public class NodeAttrController {
    private final NodeAttrService service;
    public NodeAttrController(NodeAttrService service) { this.service = service; }

    @GetMapping("/api/core/nodes/{nodeId}/attributes")
    public NodeAttrDtos.NodeAttrView get(@PathVariable UUID nodeId) { return service.get(nodeId); }

    @PutMapping("/api/core/nodes/{nodeId}/attributes")
    public NodeAttrDtos.NodeAttrView replace(@PathVariable UUID nodeId,
        @Valid @RequestBody NodeAttrDtos.ReplaceRequest request) {
        return service.replace(nodeId, request);
    }

    @PatchMapping("/api/core/nodes/{nodeId}/attributes")
    public NodeAttrDtos.NodeAttrView patch(@PathVariable UUID nodeId,
        @Valid @RequestBody NodeAttrDtos.PatchRequest request) {
        return service.patch(nodeId, request);
    }

    @DeleteMapping("/api/core/nodes/{nodeId}/attributes")
    public NodeAttrDtos.NodeAttrView clear(@PathVariable UUID nodeId, @RequestParam long expectedVersion) {
        return service.clear(nodeId, expectedVersion);
    }

    @PostMapping("/api/core/node-attributes:batch-get")
    public NodeAttrDtos.BatchView batchGet(@Valid @RequestBody NodeAttrDtos.BatchGetRequest request) {
        return service.batchGet(request.nodeIds());
    }
}