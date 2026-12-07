package io.framework.core.node;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/core/node-types")
public class NodeTypeController {
    private final NodeTypeService service;
    public NodeTypeController(NodeTypeService service) { this.service = service; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public NodeTypeDtos.NodeTypeView create(@Valid @RequestBody NodeTypeDtos.CreateRequest request) {
        return service.create(request);
    }

    @GetMapping("/{id}")
    public NodeTypeDtos.NodeTypeView get(@PathVariable UUID id) { return service.get(id); }

    @PutMapping("/{id}")
    public NodeTypeDtos.NodeTypeView update(@PathVariable UUID id, @Valid @RequestBody NodeTypeDtos.UpdateRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void retire(@PathVariable UUID id, @RequestParam long expectedRevision) {
        service.retire(id, expectedRevision);
    }

    @GetMapping
    public NodeTypeDtos.PageView list(@RequestParam(required=false) String namespace,
        @RequestParam(required=false) String status, @RequestParam(defaultValue="0") int page,
        @RequestParam(defaultValue="20") int size) {
        return service.list(namespace, status, page, size);
    }
}