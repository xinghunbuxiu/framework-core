package io.framework.core.node;

import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.node.SystemNodeContribution;
import io.framework.core.gate.GateRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Combines trusted startup contributions atomically; no authentication provider implementation is
 * known here.
 */
@Component
public class SystemNodeRegistrar {
    private final GateRegistry gate;
    private final NodeAvailability availability;
    private final NodeRelationService relations;
    private final List<SystemNodeContribution> contributions;

    public SystemNodeRegistrar(
            GateRegistry gate,
            NodeAvailability availability,
            NodeRelationService relations,
            List<SystemNodeContribution> contributions) {
        this.gate = gate;
        this.availability = availability;
        this.relations = relations;
        this.contributions = List.copyOf(contributions);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        Map<UUID, List<SystemNodeContribution>> byNode = new LinkedHashMap<>();
        for (var contribution : contributions) {
            if (!availability.isActive(contribution.manifest().nodeId()))
                throw new IllegalStateException("System contribution Node must be active");
            byNode.computeIfAbsent(contribution.manifest().nodeId(), ignored -> new ArrayList<>())
                    .add(contribution);
        }
        List<GateRegistry.NodeRegistration> registrations = new ArrayList<>();
        for (var node : byNode.entrySet()) {
            String nodeType = node.getValue().get(0).manifest().nodeType();
            Map<String, NodeHandler> handlers = new LinkedHashMap<>();
            List<NodeManifest.Entry> entries = new ArrayList<>();
            for (var contribution : node.getValue()) {
                if (!nodeType.equals(contribution.manifest().nodeType()))
                    throw new IllegalArgumentException("System contribution NodeType mismatch");
                entries.addAll(contribution.manifest().entries());
                contribution
                        .handlers()
                        .forEach(
                                (action, handler) -> {
                                    if (handlers.putIfAbsent(action, handler) != null)
                                        throw new IllegalArgumentException(
                                                "Duplicate system action: " + action);
                                });
            }
            registrations.add(
                    new GateRegistry.NodeRegistration(
                            new NodeManifest("1", node.getKey(), nodeType, entries), handlers));
        }
        if (registrations.isEmpty()) return;
        gate.registerBatch(registrations);
        try {
            for (var contribution : contributions)
                for (String action : contribution.administratorActions())
                    relations.ensurePlatformAdministratorActionGrant(action);
        } catch (RuntimeException failure) {
            gate.unregisterBatch(List.copyOf(byNode.keySet()));
            throw new IllegalStateException(
                    "Could not provision system administration grants", failure);
        }
    }

    public List<String> administrativeActionIds() {
        return contributions.stream()
                .flatMap(value -> value.administratorActions().stream())
                .toList();
    }
}
