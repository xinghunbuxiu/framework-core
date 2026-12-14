package io.framework.core.gate;

import io.framework.api.node.NodeManifest;
import io.framework.core.auth.service.ServiceTokenService;
import io.framework.core.node.NodeAvailability;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Read-only discovery boundary for authenticated SERVICE principals.
 * Catalog visibility never grants permission; Gate authorizes every invocation.
 */
@RestController
@RequestMapping("/gate")
public class GateActionCatalogController {
    private static final int CATALOG_SCHEMA_VERSION = 1;

    private final GateRegistry gate;
    private final NodeAvailability nodes;
    private final ServiceTokenService serviceTokens;

    public GateActionCatalogController(GateRegistry gate, NodeAvailability nodes,
                                       ServiceTokenService serviceTokens) {
        this.gate = gate;
        this.nodes = nodes;
        this.serviceTokens = serviceTokens;
    }

    @GetMapping(value = "/catalog", produces = MediaType.APPLICATION_JSON_VALUE)
    public ActionCatalog list(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        HttpServletResponse response
    ) {
        serviceTokens.validate(authorization == null ? "" : authorization);
        response.setHeader("Cache-Control", "no-store");

        List<ActionDescriptor> actions = gate.externalEntries().stream()
            .filter(entry -> nodes.isActive(entry.nodeId()))
            .map(entry -> new ActionDescriptor(
                entry.declaration().action(),
                entry.declaration().inputSchema(),
                entry.declaration().outputSchema(),
                entry.declaration().clientAuthentication() == NodeManifest.Requirement.REQUIRED,
                entry.declaration().humanAuthentication() == NodeManifest.Requirement.REQUIRED))
            .toList();
        return new ActionCatalog(CATALOG_SCHEMA_VERSION, actions);
    }

    public record ActionCatalog(int schemaVersion, List<ActionDescriptor> actions) {}
    public record ActionDescriptor(
        String action,
        com.fasterxml.jackson.databind.JsonNode inputSchema,
        com.fasterxml.jackson.databind.JsonNode outputSchema,
        boolean requiresService,
        boolean requiresHuman
    ) {}
}
