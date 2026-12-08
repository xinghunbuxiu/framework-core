package io.framework.core.node;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/core/nodes")
public class NodeController {
    private final NodeService service;
    public NodeController(NodeService service) { this.service = service; }

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public NodeDtos.NodeView create(@Valid @RequestBody NodeDtos.CreateRequest request) { return service.create(request); }

    @GetMapping("/{id}")
    public NodeDtos.NodeView get(@PathVariable UUID id) { return service.get(id); }

    @PutMapping("/{id}")
    public NodeDtos.NodeView update(@PathVariable UUID id, @Valid @RequestBody NodeDtos.UpdateRequest request) { return service.update(id, request); }

    @PostMapping("/{id}/archive")
    public NodeDtos.NodeView archive(@PathVariable UUID id, @Valid @RequestBody NodeDtos.TransitionRequest request) {
        return service.archive(id, request.expectedRevision());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id, @RequestParam long expectedRevision) { service.delete(id, expectedRevision); }

    @GetMapping
    public NodeDtos.PageView list(@RequestParam(required=false) UUID parentId,
        @RequestParam(required=false) UUID typeId, @RequestParam(required=false) String status,
        @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) {
        return service.list(parentId, typeId, status, page, size);
    }
}