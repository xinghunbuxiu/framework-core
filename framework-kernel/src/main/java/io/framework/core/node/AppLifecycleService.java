package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.node.NodeStatus;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.PlatformAdministratorGuard;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Controls the reversible operational suspension of a registered App Node. */
@Service
public class AppLifecycleService {
    private final NodeService nodes;
    private final NodeRelationService relations;
    private final PlatformAdministratorGuard administrators;
    private final ObjectMapper mapper;

    public AppLifecycleService(
            NodeService nodes,
            NodeRelationService relations,
            PlatformAdministratorGuard administrators,
            ObjectMapper mapper) {
        this.nodes = nodes;
        this.relations = relations;
        this.administrators = administrators;
        this.mapper = mapper;
    }

    @Transactional
    public SuspensionView suspend(UUID appNodeId, String reason, AuthenticatedContext context) {
        administrators.requireHumanAdministrator(context);
        if (reason == null || reason.isBlank() || reason.length() > 1000)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A suspension reason between 1 and 1000 characters is required");

        NodeDtos.NodeView app = nodes.get(appNodeId);
        if (!PlatformBootstrap.APP_TYPE_ID.equals(app.typeId()))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "Only an App Node can be suspended");
        if (!NodeStatus.ACTIVE.matches(app.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only an active App Node can be suspended");

        ObjectNode attributes = mapper.createObjectNode().put("reason", reason);
        NodeRelationDtos.RelationView relation =
                relations.createPlatformAuthorized(
                        new NodeRelationDtos.CreateRequest(
                                appNodeId,
                                NodeCodes.APP_SUSPENDED,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                null,
                                null,
                                attributes),
                        context);
        return view(relation);
    }

    @Transactional
    public SuspensionView resume(
            UUID suspensionRelationId, long expectedRevision, AuthenticatedContext context) {
        administrators.requireHumanAdministrator(context);
        NodeRelationDtos.RelationView relation =
                relations.revokePlatformAuthorized(
                        suspensionRelationId,
                        expectedRevision,
                        NodeCodes.APP_SUSPENDED,
                        PlatformBootstrap.APP_TYPE_ID,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        context);
        return view(relation);
    }

    private SuspensionView view(NodeRelationDtos.RelationView relation) {
        return new SuspensionView(
                relation.sourceNodeId(),
                relation.id(),
                relation.status(),
                relation.revision(),
                relation.attributes());
    }

    public record SuspensionView(
            UUID appNodeId,
            UUID suspensionRelationId,
            String status,
            long revision,
            com.fasterxml.jackson.databind.JsonNode attributes) {}
}
