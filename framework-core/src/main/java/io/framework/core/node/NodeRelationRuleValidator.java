package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class NodeRelationRuleValidator {
    private final JsonSchema contract;
    private final NodeSchemaValidator attributeSchemaValidator;

    public NodeRelationRuleValidator(ObjectMapper objectMapper,
                                     NodeSchemaValidator attributeSchemaValidator) {
        this.attributeSchemaValidator = attributeSchemaValidator;
        try (InputStream input = new ClassPathResource(
                "schemas/node-relation-rules-v1.schema.json").getInputStream()) {
            JsonNode schema = objectMapper.readTree(input);
            this.contract = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
                .getSchema(schema);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot load Node relation rule contract schema", e);
        }
    }

    public void validate(JsonNode relationRules) {
        if (relationRules == null || !relationRules.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "relationRules must be a versioned JSON object");
        }

        Set<ValidationMessage> errors = contract.validate(relationRules);
        if (!errors.isEmpty()) {
            String detail = errors.stream().map(ValidationMessage::getMessage)
                .sorted().limit(8).collect(Collectors.joining("; "));
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "relationRules do not satisfy schemaVersion 1: " + detail);
        }

        Set<String> relationTypes = new HashSet<>();
        for (JsonNode rule : relationRules.path("outgoing")) {
            String type = rule.path("type").asText();
            if (!relationTypes.add(type)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Duplicate outgoing relation type: " + type);
            }
            JsonNode attributesSchema = rule.get("attributesSchema");
            if (attributesSchema != null) {
                attributeSchemaValidator.assertSchema(attributesSchema);
            }
        }
    }
}