package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Validates the single active relation-rule contract and acquires invariant locks in the caller
 * transaction. Does not own relation state transitions.
 */
final class NodeRelationRules {

    NodeRelationRules(
            NodeRelationRepository relations,
            ObjectMapper objectMapper,
            NodeSchemaValidator schemaValidator) {
        this.relations = relations;
        this.objectMapper = objectMapper;
        this.schemaValidator = schemaValidator;
    }

    private final NodeRelationRepository relations;

    private final ObjectMapper objectMapper;

    private final NodeSchemaValidator schemaValidator;

    void validateTargetType(RelationRule rule, NodeTypeDtos.NodeTypeView targetType) {
        String identity = targetType.namespace() + "/" + targetType.code();
        if (!rule.targetTypes().isEmpty() && !rule.targetTypes().contains(identity))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Target NodeType is not allowed by relation rules");
    }

    void validateValidity(OffsetDateTime validFrom, OffsetDateTime validUntil, OffsetDateTime now) {
        if (validUntil != null && !validUntil.isAfter(validFrom))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "validUntil must be later than validFrom");
        if (validUntil != null && !validUntil.isAfter(now))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "validUntil must be in the future");
    }

    RelationRule findRule(JsonNode rules, String relationType) {
        JsonNode outgoing = rules == null ? null : rules.get("outgoing");
        if (rules == null
                || rules.path("schemaVersion").asInt(-1) != 2
                || outgoing == null
                || !outgoing.isArray())
            throw new IllegalStateException(
                    "Stored NodeType relationRules violate schemaVersion 2");
        for (JsonNode item : outgoing) {
            if (!item.isObject() || !relationType.equals(text(item, "type"))) continue;
            JsonNode targets = item.get("targetTypes");
            JsonNode cardinalityNode = item.get("cardinality");
            JsonNode uniquenessNode = item.get("uniqueness");
            JsonNode allowSelfNode = item.get("allowSelf");
            JsonNode acyclicNode = item.get("acyclic");
            requireRuleShape(
                    targets,
                    cardinalityNode,
                    uniquenessNode,
                    allowSelfNode,
                    acyclicNode,
                    relationType);
            Set<String> targetTypes = new HashSet<>();
            for (JsonNode value : targets) {
                if (!value.isTextual())
                    throw new IllegalStateException(
                            "Stored relation targetTypes contains a non-string value");
                targetTypes.add(value.asText());
            }
            String cardinality = cardinalityNode.asText();
            String uniqueness = uniquenessNode.asText();
            if (!Set.of("ONE_TO_ONE", "ONE_TO_MANY", "MANY_TO_ONE", "MANY_TO_MANY")
                            .contains(cardinality)
                    || !Set.of("GLOBAL", "PER_DECLARER", "PER_SOURCE").contains(uniqueness)) {
                throw new IllegalStateException(
                        "Stored relation rule contains an unsupported invariant: " + relationType);
            }
            String declarerPolicy = text(item, "declarerPolicy");
            if (!Set.of(NodeCodes.DECLARER_SOURCE_OWNER, NodeCodes.DECLARER_PLATFORM_ONLY)
                    .contains(declarerPolicy))
                throw new IllegalStateException(
                        "Stored relation rule has an unsupported declarerPolicy: " + relationType);
            return new RelationRule(
                    targetTypes,
                    cardinality,
                    uniqueness,
                    declarerPolicy,
                    allowSelfNode.asBoolean(),
                    acyclicNode.asBoolean(),
                    item.get("attributesSchema"));
        }
        throw new ResponseStatusException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Relation type is not allowed by source NodeType: " + relationType);
    }

    String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    void lockInvariants(
            UUID sourceNodeTypeId,
            String relationType,
            UUID sourceNodeId,
            UUID targetNodeId,
            UUID declaredByNodeId,
            String uniquenessMode,
            boolean acyclic,
            JsonNode attributes) {
        List<String> lockKeys = new ArrayList<>();
        String uniquenessIdentity =
                uniquenessMode + ":" + sourceNodeTypeId + ":" + relationType + ":" + sourceNodeId;
        if (!NodeCodes.UNIQUENESS_PER_SOURCE.equals(uniquenessMode))
            uniquenessIdentity += ":" + targetNodeId;
        if (NodeCodes.UNIQUENESS_PER_DECLARER.equals(uniquenessMode))
            uniquenessIdentity += ":" + declaredByNodeId;
        JsonNode actionId = attributes == null ? null : attributes.get("actionId");
        if (isActionScopedRelation(relationType) && actionId != null && actionId.isTextual())
            uniquenessIdentity += ":actionId:" + actionId.asText();
        lockKeys.add("node-relation:uniqueness:" + uniquenessIdentity);
        lockKeys.add(
                "node-relation:outgoing:"
                        + sourceNodeTypeId
                        + ":"
                        + relationType
                        + ":"
                        + sourceNodeId);
        lockKeys.add(
                "node-relation:incoming:"
                        + sourceNodeTypeId
                        + ":"
                        + relationType
                        + ":"
                        + targetNodeId);
        if (acyclic) {
            lockKeys.add("node-relation:graph:" + sourceNodeTypeId + ":" + relationType);
        }
        relations.acquireInvariantLocks(lockKeys);
    }

    boolean isActionScopedRelation(String relationType) {
        return NodeCodes.AUTH_GRANTS_ACTION.equals(relationType)
                || NodeCodes.APP_GRANTS_ACTION.equals(relationType)
                || NodeCodes.APP_REQUESTS_ACTION.equals(relationType);
    }

    String uniquenessKey(
            NodeRelationDtos.CreateRequest request, UUID sourceNodeTypeId, String mode) {
        ObjectNode key = objectMapper.createObjectNode();
        key.put("mode", mode);
        key.put("sourceNodeTypeId", sourceNodeTypeId.toString());
        key.put("relationType", request.relationType());
        key.put("sourceNodeId", request.sourceNodeId().toString());
        if (!NodeCodes.UNIQUENESS_PER_SOURCE.equals(mode))
            key.put("targetNodeId", request.targetNodeId().toString());
        if (NodeCodes.UNIQUENESS_PER_DECLARER.equals(mode))
            key.put("declaredByNodeId", request.declaredByNodeId().toString());
        JsonNode actionId =
                request.attributes() == null ? null : request.attributes().get("actionId");
        if (isActionScopedRelation(request.relationType())
                && actionId != null
                && actionId.isTextual()) key.put("actionId", actionId.asText());
        try {
            return objectMapper.writeValueAsString(key);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot serialize relation uniqueness key", e);
        }
    }

    void validateAttributes(RelationRule rule, JsonNode attributes) {
        if (attributes == null || !attributes.isObject())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Relation attributes must be a JSON object");
        if (rule.attributesSchema() == null) {
            if (!attributes.isEmpty())
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "Relation rule does not declare attributesSchema; only empty attributes are allowed");
            return;
        }
        schemaValidator.validate(rule.attributesSchema(), attributes);
    }

    String writeAttributes(JsonNode attributes) {
        try {
            return objectMapper.writeValueAsString(attributes);
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot serialize relation attributes", e);
        }
    }

    private void requireRuleShape(
            JsonNode targets,
            JsonNode cardinalityNode,
            JsonNode uniquenessNode,
            JsonNode allowSelfNode,
            JsonNode acyclicNode,
            String relationType) {
        if (targets == null
                || !targets.isArray()
                || cardinalityNode == null
                || !cardinalityNode.isTextual()
                || uniquenessNode == null
                || !uniquenessNode.isTextual()
                || allowSelfNode == null
                || !allowSelfNode.isBoolean()
                || acyclicNode == null
                || !acyclicNode.isBoolean()) {
            throw new IllegalStateException(
                    "Stored relation rule violates the v2 contract: " + relationType);
        }
    }

    record RelationRule(
            Set<String> targetTypes,
            String cardinality,
            String uniqueness,
            String declarerPolicy,
            boolean allowSelf,
            boolean acyclic,
            JsonNode attributesSchema) {}
}
