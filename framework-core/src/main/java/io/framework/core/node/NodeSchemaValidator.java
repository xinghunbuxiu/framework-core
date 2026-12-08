package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class NodeSchemaValidator {
    private final JsonSchemaFactory factory =
        JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);

    public void assertSchema(JsonNode schema) {
        if (schema == null || !schema.isObject())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "attributesSchema must be a JSON object");
        try {
            factory.getSchema(schema);
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid JSON Schema: " + e.getMessage());
        }
    }

    public void validate(JsonNode schema, JsonNode attributes) {
        assertSchema(schema);
        Set<ValidationMessage> errors = factory.getSchema(schema).validate(attributes);
        if (!errors.isEmpty()) {
            String detail = errors.stream().map(ValidationMessage::getMessage)
                .sorted().limit(8).collect(Collectors.joining("; "));
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "Node attributes do not satisfy NodeType schema: " + detail);
        }
    }
}