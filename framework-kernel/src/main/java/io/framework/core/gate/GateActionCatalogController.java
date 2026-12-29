package io.framework.core.gate;

import io.framework.api.node.NodeManifest;
import io.framework.api.security.ServiceAuthentication;
import io.framework.core.node.NodeAvailability;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only discovery boundary for authenticated SERVICE principals. Catalog visibility never
 * grants permission; Gate authorizes every invocation. Schema version 2 (ADR-0111): capability +
 * packs; no v1 dual-read.
 */
@RestController
@RequestMapping("/gate")
public class GateActionCatalogController {
    public static final int CATALOG_SCHEMA_VERSION = 2;

    private final GateRegistry gate;
    private final NodeAvailability nodes;
    private final ServiceAuthentication serviceTokens;

    public GateActionCatalogController(
            GateRegistry gate, NodeAvailability nodes, ServiceAuthentication serviceTokens) {
        this.gate = gate;
        this.nodes = nodes;
        this.serviceTokens = serviceTokens;
    }

    @GetMapping(value = "/catalog", produces = MediaType.APPLICATION_JSON_VALUE)
    public ActionCatalog list(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            HttpServletResponse response) {
        serviceTokens.validate(authorization == null ? "" : authorization);
        response.setHeader("Cache-Control", "no-store");

        List<GateRegistry.RegisteredEntry> active =
                gate.externalEntries().stream()
                        .filter(entry -> nodes.isActive(entry.nodeId()))
                        .toList();

        List<ActionDescriptor> actions = new ArrayList<>(active.size());
        for (GateRegistry.RegisteredEntry entry : active) {
            NodeManifest.Entry declaration = entry.declaration();
            actions.add(
                    new ActionDescriptor(
                            declaration.action(),
                            CapabilityPackCatalog.capabilityOf(declaration.action()),
                            entry.nodeType(),
                            declaration.inputSchema(),
                            declaration.outputSchema(),
                            declaration.clientAuthentication() == NodeManifest.Requirement.REQUIRED,
                            declaration.humanAuthentication()
                                    == NodeManifest.Requirement.REQUIRED));
        }

        List<PackDescriptor> packs =
                CapabilityPackCatalog.projectAll(active).stream()
                        .map(
                                projection ->
                                        new PackDescriptor(
                                                projection.id(),
                                                projection.capabilities(),
                                                projection.complete(),
                                                projection.missingCapabilities(),
                                                projection.actions()))
                        .toList();
        return new ActionCatalog(CATALOG_SCHEMA_VERSION, actions, packs);
    }

    public record ActionCatalog(
            int schemaVersion, List<ActionDescriptor> actions, List<PackDescriptor> packs) {
        public ActionCatalog {
            actions = List.copyOf(actions);
            packs = List.copyOf(packs);
        }
    }

    public record ActionDescriptor(
            String action,
            String capability,
            String nodeType,
            com.fasterxml.jackson.databind.JsonNode inputSchema,
            com.fasterxml.jackson.databind.JsonNode outputSchema,
            boolean requiresService,
            boolean requiresHuman) {}

    public record PackDescriptor(
            String id,
            List<String> capabilities,
            boolean complete,
            List<String> missingCapabilities,
            List<String> actions) {
        public PackDescriptor {
            capabilities = List.copyOf(capabilities);
            missingCapabilities = List.copyOf(missingCapabilities);
            actions = List.copyOf(actions);
        }
    }
}
