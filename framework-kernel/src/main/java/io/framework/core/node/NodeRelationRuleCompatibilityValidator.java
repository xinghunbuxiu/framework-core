package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class NodeRelationRuleCompatibilityValidator {
    private final NodeRelationRepository relations;
    private final NodeSchemaValidator schemaValidator;
    private final Clock clock;

    public NodeRelationRuleCompatibilityValidator(
            NodeRelationRepository relations, NodeSchemaValidator schemaValidator, Clock clock) {
        this.relations = relations;
        this.schemaValidator = schemaValidator;
        this.clock = clock;
    }

    public void assertCompatible(UUID sourceNodeTypeId, JsonNode proposedRules) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        Map<String, JsonNode> proposedByType = new HashMap<>();
        for (JsonNode rule : proposedRules.path("outgoing")) {
            proposedByType.put(rule.path("type").asText(), rule);
        }

        var existingRelations = relations.findLiveBySourceNodeType(sourceNodeTypeId, now);
        for (var relation : existingRelations) {
            JsonNode rule = proposedByType.get(relation.relationType());
            if (rule == null) {
                throw conflict(
                        "New relationRules remove relation type "
                                + relation.relationType()
                                + " while live relation "
                                + relation.id()
                                + " still exists");
            }
            validateTargetType(relation, rule);
            validateDeclarerPolicy(relation, rule);
            validateAttributes(relation, rule);
            if (relation.sourceNodeId().equals(relation.targetNodeId())
                    && !rule.path("allowSelf").asBoolean()) {
                throw conflict("New relationRules disallow self relation " + relation.id());
            }
        }

        existingRelations.stream()
                .map(NodeRelationRepository.ExistingRelation::relationType)
                .distinct()
                .forEach(
                        relationType -> {
                            JsonNode rule = proposedByType.get(relationType);
                            String cardinality = rule.path("cardinality").asText();
                            String uniqueness = rule.path("uniqueness").asText();
                            if (relations.hasCardinalityViolation(
                                    sourceNodeTypeId, relationType, cardinality, now)) {
                                throw conflict(
                                        "New cardinality rule would invalidate existing "
                                                + relationType
                                                + " relations");
                            }
                            if (relations.hasUniquenessViolation(
                                    sourceNodeTypeId, relationType, uniqueness, now)) {
                                throw conflict(
                                        "New uniqueness rule would invalidate existing "
                                                + relationType
                                                + " relations");
                            }
                            if (rule.path("acyclic").asBoolean()
                                    && relations.hasCycle(sourceNodeTypeId, relationType, now)) {
                                throw conflict(
                                        "New acyclic rule would invalidate existing "
                                                + relationType
                                                + " relations");
                            }
                            boolean keyModeChanged =
                                    existingRelations.stream()
                                            .filter(
                                                    relation ->
                                                            relationType.equals(
                                                                    relation.relationType()))
                                            .anyMatch(
                                                    relation ->
                                                            !uniqueness.equals(
                                                                    relation.uniquenessKey()
                                                                            .path("mode")
                                                                            .asText()));
                            if (keyModeChanged) {
                                relations.rewriteUniquenessKeys(
                                        sourceNodeTypeId, relationType, uniqueness, now);
                            }
                        });
    }

    private void validateDeclarerPolicy(
            NodeRelationRepository.ExistingRelation relation, JsonNode rule) {
        String policy = rule.path("declarerPolicy").asText();
        boolean compatible =
                switch (policy) {
                    case NodeCodes.DECLARER_SOURCE_OWNER ->
                            relation.sourceNodeId().equals(relation.declaredByNodeId());
                    case NodeCodes.DECLARER_PLATFORM_ONLY ->
                            PlatformBootstrap.PLATFORM_NODE_ID.equals(relation.declaredByNodeId());
                    default -> false;
                };
        if (!compatible) {
            throw conflict(
                    "New declarerPolicy would invalidate existing relation " + relation.id());
        }
    }

    private void validateAttributes(
            NodeRelationRepository.ExistingRelation relation, JsonNode rule) {
        JsonNode attributesSchema = rule.get("attributesSchema");
        if (attributesSchema == null) {
            if (!relation.attributes().isEmpty()) {
                throw conflict(
                        "New relation rule removes attributesSchema while relation "
                                + relation.id()
                                + " still has attributes");
            }
            return;
        }
        try {
            schemaValidator.validate(attributesSchema, relation.attributes());
        } catch (ResponseStatusException invalid) {
            throw conflict(
                    "New attributesSchema would invalidate existing relation " + relation.id());
        }
    }

    private void validateTargetType(
            NodeRelationRepository.ExistingRelation relation, JsonNode rule) {
        String targetType = relation.targetTypeIdentity();
        if (targetType == null) {
            throw conflict(
                    "Existing relation " + relation.id() + " has no resolvable target NodeType");
        }
        JsonNode allowedTargets = rule.path("targetTypes");
        if (!allowedTargets.isArray()) {
            throw new IllegalStateException("Validated relation rule targetTypes must be an array");
        }
        if (!allowedTargets.isEmpty() && !contains(allowedTargets, targetType)) {
            throw conflict(
                    "New targetTypes rule would invalidate existing relation " + relation.id());
        }
    }

    private boolean contains(JsonNode values, String expected) {
        for (JsonNode value : values) {
            if (expected.equals(value.asText())) return true;
        }
        return false;
    }

    private ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
