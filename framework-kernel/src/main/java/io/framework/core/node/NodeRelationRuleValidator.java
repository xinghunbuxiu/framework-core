package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class NodeRelationRuleValidator {
    private final JsonSchema contract;
    private final NodeSchemaValidator attributeSchemaValidator;

    public NodeRelationRuleValidator(
            ObjectMapper objectMapper, NodeSchemaValidator attributeSchemaValidator) {
        this.attributeSchemaValidator = attributeSchemaValidator;
        this.contract = loadContract(objectMapper, "schemas/node-relation-rules.schema.json");
    }

    private JsonSchema loadContract(ObjectMapper objectMapper, String resource) {
        try (InputStream input = new ClassPathResource(resource).getInputStream()) {
            JsonNode schema = objectMapper.readTree(input);
            return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(schema);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Cannot load Node relation rule contract schema: " + resource, exception);
        }
    }

    public void validate(JsonNode relationRules) {
        if (relationRules == null || !relationRules.isObject()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "relationRules must be a versioned JSON object");
        }

        JsonNode versionNode = relationRules.get("schemaVersion");
        if (versionNode == null || !versionNode.isIntegralNumber() || versionNode.intValue() != 2)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "relationRules must use schemaVersion 2");

        Set<ValidationMessage> errors = contract.validate(relationRules);
        if (!errors.isEmpty()) {
            String detail =
                    errors.stream()
                            .map(ValidationMessage::getMessage)
                            .sorted()
                            .limit(8)
                            .collect(Collectors.joining("; "));
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "relationRules do not satisfy schemaVersion 2: " + detail);
        }

        Set<String> relationTypes = new HashSet<>();
        for (JsonNode rule : relationRules.path("outgoing")) {
            String type = rule.path("type").asText();
            if (!relationTypes.add(type)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Duplicate outgoing relation type: " + type);
            }
            JsonNode attributesSchema = rule.get("attributesSchema");
            if (attributesSchema != null) {
                attributeSchemaValidator.assertSchema(attributesSchema);
            }
        }
    }
}
