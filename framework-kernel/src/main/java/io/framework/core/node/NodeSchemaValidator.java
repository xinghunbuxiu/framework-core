package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class NodeSchemaValidator {
    private final JsonSchemaFactory factory =
            JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);

    public void assertSchema(JsonNode schema) {
        if (schema == null || !schema.isObject())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "attributesSchema must be a JSON object");
        try {
            validateSchemaTypes(schema);
            factory.getSchema(schema);
        } catch (RuntimeException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid JSON Schema: " + e.getMessage());
        }
    }

    private void validateSchemaTypes(JsonNode schema) {
        if (schema.isObject()) {
            JsonNode type = schema.get("type");
            if (type != null) {
                if (type.isTextual()) {
                    requireKnownType(type.asText());
                } else if (type.isArray() && !type.isEmpty()) {
                    for (JsonNode value : type) {
                        if (!value.isTextual())
                            throw new IllegalArgumentException(
                                    "JSON Schema type entries must be strings");
                        requireKnownType(value.asText());
                    }
                } else {
                    throw new IllegalArgumentException(
                            "JSON Schema type must be a string or non-empty array of strings");
                }
            }
            schema.elements().forEachRemaining(this::validateSchemaTypes);
        } else if (schema.isArray()) {
            schema.elements().forEachRemaining(this::validateSchemaTypes);
        }
    }

    private void requireKnownType(String type) {
        if (!Set.of("array", "boolean", "integer", "null", "number", "object", "string")
                .contains(type))
            throw new IllegalArgumentException("Unsupported JSON Schema type: " + type);
    }

    public void validate(JsonNode schema, JsonNode attributes) {
        assertSchema(schema);
        Set<ValidationMessage> errors = factory.getSchema(schema).validate(attributes);
        if (!errors.isEmpty()) {
            String detail =
                    errors.stream()
                            .map(ValidationMessage::getMessage)
                            .sorted()
                            .limit(8)
                            .collect(Collectors.joining("; "));
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Node attributes do not satisfy NodeType schema: " + detail);
        }
    }
}
