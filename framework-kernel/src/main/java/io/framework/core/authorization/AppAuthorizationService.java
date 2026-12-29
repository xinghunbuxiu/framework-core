package io.framework.core.authorization;

import com.fasterxml.jackson.databind.JsonNode;
import io.framework.api.app.AppManifestSnapshot;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.gate.CapabilityPackCatalog;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.AppAuthorizationRelationStore;
import io.framework.core.node.NodeAvailability;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeRelationDtos;
import io.framework.core.node.NodeRelationService;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.node.RelationActorResolver;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Reviews App-owned action requests. A decision and its resulting grant commit atomically. Request
 * intent is never interpreted as an authorization grant.
 */
@Service
public class AppAuthorizationService {
    private final PlatformAdministratorGuard administratorGuard;
    private final AppAuthorizationRelationStore relations;
    private final AppAuthorizationReviewRepository reviews;
    private final GateRegistry gate;
    private final NodeAvailability nodes;
    private final NodeService nodeService;
    private final AppManifestAuthorization manifestAuthorization;
    private final NodeRelationService nodeRelations;
    private final RelationActorResolver actorResolver;
    private final Clock clock;

    public AppAuthorizationService(
            PlatformAdministratorGuard administratorGuard,
            AppAuthorizationRelationStore relations,
            AppAuthorizationReviewRepository reviews,
            GateRegistry gate,
            NodeAvailability nodes,
            NodeService nodeService,
            AppManifestAuthorization manifestAuthorization,
            NodeRelationService nodeRelations,
            RelationActorResolver actorResolver,
            Clock clock) {
        this.administratorGuard = administratorGuard;
        this.relations = relations;
        this.reviews = reviews;
        this.gate = gate;
        this.nodes = nodes;
        this.nodeService = nodeService;
        this.manifestAuthorization = manifestAuthorization;
        this.nodeRelations = nodeRelations;
        this.actorResolver = actorResolver;
        this.clock = clock;
    }

    @Transactional
    public NodeRelationDtos.RelationView submitRequest(
            String actionId, String manifestVersion, AuthenticatedContext appContext) {
        RelationActorResolver.RelationActor actor = actorResolver.resolve(appContext);
        if (!AuthorizationCodes.ACTOR_SERVICE.equals(actor.kind())
                || actor.declarerNodeId() == null)
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "App action requests require one authenticated SERVICE principal");
        if (actionId == null
                || actionId.isBlank()
                || manifestVersion == null
                || manifestVersion.isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A registered action ID and App Manifest version are required");
        AppManifestSnapshot manifest =
                manifestAuthorization.requireCurrentDeclaration(
                        actor.declarerNodeId(), manifestVersion, actionId);
        GateRegistry.RegisteredEntry entry = gate.find(actionId);
        if (entry == null)
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Requested action is not registered in Gate");
        NodeManifest.Entry declaration = entry.declaration();
        if (declaration.exposure() != NodeManifest.Exposure.EXTERNAL
                || declaration.clientAuthentication() != NodeManifest.Requirement.REQUIRED
                || declaration.authorization() != NodeManifest.Requirement.REQUIRED)
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "App requests are limited to external actions requiring SERVICE authentication and Framework authorization");
        var attributes =
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance
                        .objectNode()
                        .put(AuthorizationCodes.ATTR_ACTION_ID, actionId)
                        .put(AuthorizationCodes.ATTR_MANIFEST_VERSION, manifestVersion)
                        .put(AuthorizationCodes.ATTR_MANIFEST_HASH, manifest.sha256());
        return nodeRelations.create(
                new NodeRelationDtos.CreateRequest(
                        actor.declarerNodeId(),
                        AuthorizationCodes.APP_REQUESTS_ACTION,
                        entry.nodeId(),
                        actor.declarerNodeId(),
                        null,
                        null,
                        attributes),
                appContext);
    }

    /**
     * Batch-submit App action requests for a complete capability pack (ADR-0111). Incomplete packs
     * and empty requestable sets fail closed; no partial submit.
     */
    @Transactional
    public PackSubmitResult submitPack(
            String packId, String manifestVersion, AuthenticatedContext appContext) {
        if (packId == null
                || packId.isBlank()
                || manifestVersion == null
                || manifestVersion.isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A capability pack id and App Manifest version are required");
        CapabilityPackCatalog.PackDefinition definition =
                CapabilityPackCatalog.find(packId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Unknown capability pack: " + packId.trim()));

        List<GateRegistry.RegisteredEntry> active =
                gate.externalEntries().stream()
                        .filter(entry -> nodes.isActive(entry.nodeId()))
                        .toList();
        CapabilityPackCatalog.PackProjection projection =
                CapabilityPackCatalog.project(definition, active);
        if (!projection.complete())
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Capability pack is incomplete; missing capabilities: "
                            + String.join(",", projection.missingCapabilities()));
        if (projection.requestableActions().isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Capability pack has no App-requestable EXTERNAL actions: " + projection.id());

        List<NodeRelationDtos.RelationView> requests = new ArrayList<>();
        for (String actionId : projection.requestableActions())
            requests.add(submitRequest(actionId, manifestVersion, appContext));
        return new PackSubmitResult(
                projection.id(),
                List.copyOf(projection.requestableActions()),
                List.copyOf(requests));
    }

    @Transactional
    public Review review(
            UUID requestRelationId,
            Decision decision,
            String reason,
            AuthenticatedContext actorContext) {
        UUID reviewerHumanNodeId = administratorGuard.requireHumanAdministrator(actorContext);
        if (requestRelationId == null || decision == null)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Request relation ID and review decision are required");
        String normalizedReason = normalizeReason(reason);

        NodeRelationDtos.RelationView request = relations.findRequestForUpdate(requestRelationId);
        if (!request.effective() || !AuthorizationRelationStatus.ACTIVE.matches(request.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Only an active, effective App action request can be reviewed");
        if (reviews.find(requestRelationId).isPresent())
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "App action request has already received a review decision");

        String actionId = requiredText(request.attributes(), AuthorizationCodes.ATTR_ACTION_ID);
        String manifestVersion =
                requiredText(request.attributes(), AuthorizationCodes.ATTR_MANIFEST_VERSION);
        AppManifestSnapshot manifest =
                manifestAuthorization.requireCurrentDeclaration(
                        request.sourceNodeId(), manifestVersion, actionId);
        String requestedManifestHash =
                requiredText(request.attributes(), AuthorizationCodes.ATTR_MANIFEST_HASH);
        if (!manifest.sha256().equals(requestedManifestHash))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "App action request does not match the immutable published Manifest content");

        GateRegistry.RegisteredEntry entry = gate.find(actionId);
        if (entry == null || !entry.nodeId().equals(request.targetNodeId()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Requested action is not currently registered by the target Node");
        if (entry.declaration().exposure() != NodeManifest.Exposure.EXTERNAL
                || entry.declaration().clientAuthentication() != NodeManifest.Requirement.REQUIRED
                || entry.declaration().authorization() != NodeManifest.Requirement.REQUIRED)
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "App grants are valid only for externally exposed actions requiring client authentication and Framework authorization");

        OffsetDateTime reviewedAt = OffsetDateTime.now(clock);
        UUID grantRelationId = null;
        if (decision == Decision.APPROVED) {
            NodeRelationDtos.RelationView grant =
                    relations.approve(requestRelationId, request, actorContext);
            grantRelationId = grant.id();
        } else {
            // A rejected request is terminal, allowing a later resubmission as a new relation.
            // The review row preserves the semantic distinction between rejection and revocation.
            relations.reject(requestRelationId, request, actorContext);
        }
        reviews.insert(
                requestRelationId,
                decision.code(),
                reviewerHumanNodeId,
                normalizedReason,
                grantRelationId,
                reviewedAt);
        return new Review(
                requestRelationId,
                decision,
                reviewerHumanNodeId,
                normalizedReason,
                grantRelationId,
                reviewedAt);
    }

    @Transactional
    public NodeRelationDtos.RelationView revokeGrant(
            UUID grantRelationId, long expectedRevision, AuthenticatedContext actorContext) {
        administratorGuard.requireHumanAdministrator(actorContext);
        if (grantRelationId == null || expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Grant relation ID and positive expected revision are required");
        AppAuthorizationReviewRepository.Review review =
                reviews.findByGrantRelationId(grantRelationId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Approved App action grant review not found"));
        if (!Decision.APPROVED.matches(review.decision()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only an approved App action grant can be revoked");
        return relations.revokeGrant(grantRelationId, expectedRevision, actorContext);
    }

    @Transactional(readOnly = true)
    public Review findReview(UUID requestRelationId, AuthenticatedContext actorContext) {
        administratorGuard.requireHumanAdministrator(actorContext);
        return reviews.find(requestRelationId)
                .map(
                        record ->
                                new Review(
                                        record.requestRelationId(),
                                        Decision.require(record.decision()),
                                        record.reviewerHumanNodeId(),
                                        record.reason(),
                                        record.grantRelationId(),
                                        record.reviewedAt()))
                .orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.NOT_FOUND,
                                        "App action request has not been reviewed"));
    }

    /** Lists ACTIVE App action requests for an App that still lack a review decision (ADR-0113). */
    @Transactional(readOnly = true)
    public NodeRelationDtos.PageView listPending(
            UUID appNodeId, int page, int size, AuthenticatedContext actorContext) {
        administratorGuard.requireHumanAdministrator(actorContext);
        if (appNodeId == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "appNodeId is required");
        NodeDtos.NodeView app = nodeService.get(appNodeId);
        if (!PlatformBootstrap.APP_TYPE_ID.equals(app.typeId()))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "App Node not found");
        return nodeRelations.listPendingAppActionRequests(appNodeId, page, size);
    }

    /**
     * Reviews every request id in one transaction. Empty/duplicate ids fail closed; any single
     * failure rolls back the whole batch (ADR-0113).
     */
    @Transactional
    public List<Review> reviewBatch(
            List<UUID> requestRelationIds,
            Decision decision,
            String reason,
            AuthenticatedContext actorContext) {
        administratorGuard.requireHumanAdministrator(actorContext);
        if (requestRelationIds == null || requestRelationIds.isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "requestRelationIds must be a non-empty list");
        if (decision == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "decision is required");
        Set<UUID> seen = new HashSet<>();
        for (UUID requestRelationId : requestRelationIds) {
            if (requestRelationId == null)
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "requestRelationIds must not contain null");
            if (!seen.add(requestRelationId))
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "requestRelationIds must not contain duplicates");
        }
        List<Review> results = new ArrayList<>(requestRelationIds.size());
        for (UUID requestRelationId : requestRelationIds)
            results.add(review(requestRelationId, decision, reason, actorContext));
        return List.copyOf(results);
    }

    private String requiredText(JsonNode attributes, String field) {
        JsonNode value = attributes == null ? null : attributes.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank())
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "App action request is missing " + field);
        return value.asText();
    }

    private String normalizeReason(String reason) {
        if (reason == null || reason.isBlank()) return null;
        String normalized = reason.trim();
        if (normalized.length() > 1000)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Review reason must not exceed 1000 characters");
        return normalized;
    }

    public enum Decision {
        APPROVED("APPROVED"),
        REJECTED("REJECTED");

        private static final Map<String, Decision> BY_CODE =
                java.util.Arrays.stream(values())
                        .collect(
                                java.util.stream.Collectors.toUnmodifiableMap(
                                        Decision::code, decision -> decision));

        private final String code;

        Decision(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }

        public boolean matches(String raw) {
            return code().equals(raw);
        }

        public static Decision require(String raw) {
            Decision decision = raw == null ? null : BY_CODE.get(raw);
            if (decision == null)
                throw new IllegalArgumentException("Unknown App authorization decision: " + raw);
            return decision;
        }
    }

    public record Review(
            UUID requestRelationId,
            Decision decision,
            UUID reviewerHumanNodeId,
            String reason,
            UUID grantRelationId,
            OffsetDateTime reviewedAt) {}

    public record PackSubmitResult(
            String packId, List<String> actionIds, List<NodeRelationDtos.RelationView> requests) {
        public PackSubmitResult {
            actionIds = List.copyOf(actionIds);
            requests = List.copyOf(requests);
        }
    }
}
