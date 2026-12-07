package io.framework.core.node;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/core/node-relations")
public class NodeRelationController {
    private final NodeRelationService service;
    public NodeRelationController(NodeRelationService service) { this.service = service; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public NodeRelationDtos.RelationView create(@Valid @RequestBody NodeRelationDtos.CreateRequest request) {
        return service.create(request);
    }

    @GetMapping("/{id}")
    public NodeRelationDtos.RelationView get(@PathVariable UUID id) { return service.get(id); }

    @PutMapping("/{id}")
    public NodeRelationDtos.RelationView update(@PathVariable UUID id,
        @Valid @RequestBody NodeRelationDtos.UpdateRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID id, @RequestParam long expectedRevision) {
        service.revoke(id, expectedRevision);
    }

    @PostMapping("/{id}/suspend")
    public NodeRelationDtos.RelationView suspend(@PathVariable UUID id,
        @Valid @RequestBody NodeRelationDtos.TransitionRequest request) {
        return service.suspend(id, request.expectedRevision());
    }

    @PostMapping("/{id}/activate")
    public NodeRelationDtos.RelationView activate(@PathVariable UUID id,
        @Valid @RequestBody NodeRelationDtos.TransitionRequest request) {
        return service.activate(id, request.expectedRevision());
    }

    @GetMapping
    public NodeRelationDtos.PageView list(@RequestParam(required=false) UUID sourceNodeId,
        @RequestParam(required=false) UUID targetNodeId, @RequestParam(required=false) String relationType,
        @RequestParam(required=false) String status, @RequestParam(defaultValue="0") int page,
        @RequestParam(defaultValue="20") int size) {
        return service.list(sourceNodeId, targetNodeId, relationType, status, page, size);
    }
}