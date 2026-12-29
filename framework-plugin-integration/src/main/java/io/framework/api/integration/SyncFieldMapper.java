package io.framework.api.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 声明式 Sync 字段映射（ADR-0120/0121）：copy / const / coalesce；缺路径 fail closed。 Host LOCAL INBOUND 与插件
 * OUTBOUND execute 共用。
 */
public final class SyncFieldMapper {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String FIELD_REQUEST = "request";
    private static final String FIELD_RESPONSE = "response";
    private static final String FIELD_OPERATION = "op";
    private static final String FIELD_SOURCE = "from";
    private static final String FIELD_TARGET = "to";
    private static final String FIELD_VALUE = "value";

    private SyncFieldMapper() {}

    public static ObjectNode apply(String sourceJson, JsonNode rules) {
        if (rules == null || !rules.isArray())
            throw new IllegalArgumentException("mapping rules must be a JSON array");
        JsonNode source;
        try {
            source =
                    MAPPER.readTree(sourceJson == null || sourceJson.isBlank() ? "{}" : sourceJson);
        } catch (Exception exception) {
            throw new IllegalArgumentException("mapping source must be JSON", exception);
        }
        if (!source.isObject())
            throw new IllegalArgumentException("mapping source must be a JSON object");
        ObjectNode target = MAPPER.createObjectNode();
        for (JsonNode rule : rules) {
            applyRule(source, target, rule);
        }
        return target;
    }

    public static void validateSpec(JsonNode spec) {
        if (spec == null || !spec.isObject())
            throw new IllegalArgumentException("mapping spec must be a JSON object");
        if (!spec.has(FIELD_REQUEST) || !spec.get(FIELD_REQUEST).isArray())
            throw new IllegalArgumentException("mapping spec.request must be an array");
        if (!spec.has(FIELD_RESPONSE) || !spec.get(FIELD_RESPONSE).isArray())
            throw new IllegalArgumentException("mapping spec.response must be an array");
        for (JsonNode rule : spec.get(FIELD_REQUEST)) validateRuleShape(rule);
        for (JsonNode rule : spec.get(FIELD_RESPONSE)) validateRuleShape(rule);
    }

    private static MappingOperation validateRuleShape(JsonNode rule) {
        if (rule == null || !rule.isObject())
            throw new IllegalArgumentException("mapping rule must be an object");
        MappingOperation operation = MappingOperation.fromWireValue(text(rule, FIELD_OPERATION));
        text(rule, FIELD_TARGET);
        switch (operation) {
            case COPY -> text(rule, FIELD_SOURCE);
            case CONST -> {
                if (!rule.has(FIELD_VALUE))
                    throw new IllegalArgumentException("mapping const requires value");
            }
            case COALESCE -> {
                JsonNode fromNode = rule.get(FIELD_SOURCE);
                if (fromNode == null || !fromNode.isArray() || fromNode.isEmpty())
                    throw new IllegalArgumentException(
                            "mapping coalesce requires non-empty from array");
                for (JsonNode pathNode : fromNode) {
                    if (pathNode == null || !pathNode.isTextual() || pathNode.asText().isBlank())
                        throw new IllegalArgumentException(
                                "mapping coalesce from entries must be paths");
                }
            }
        }
        return operation;
    }

    private static void applyRule(JsonNode source, ObjectNode target, JsonNode rule) {
        MappingOperation operation = validateRuleShape(rule);
        switch (operation) {
            case COPY -> {
                String from = text(rule, FIELD_SOURCE);
                String to = text(rule, FIELD_TARGET);
                JsonNode value = readPath(source, from);
                if (value == null)
                    throw new IllegalArgumentException("mapping copy missing path: " + from);
                writePath(target, to, value.deepCopy());
            }
            case CONST ->
                    writePath(target, text(rule, FIELD_TARGET), rule.get(FIELD_VALUE).deepCopy());
            case COALESCE -> {
                JsonNode chosen = null;
                for (JsonNode pathNode : rule.get(FIELD_SOURCE)) {
                    JsonNode value = readPath(source, pathNode.asText());
                    if (value != null && !value.isNull()) {
                        chosen = value;
                        break;
                    }
                }
                if (chosen == null)
                    throw new IllegalArgumentException("mapping coalesce matched no path");
                writePath(target, text(rule, FIELD_TARGET), chosen.deepCopy());
            }
        }
    }

    private static String text(JsonNode rule, String field) {
        JsonNode node = rule.get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank())
            throw new IllegalArgumentException("mapping rule." + field + " is required");
        return node.asText().trim();
    }

    private static JsonNode readPath(JsonNode root, String path) {
        String[] parts = splitPath(path);
        JsonNode current = root;
        for (String part : parts) {
            if (current == null || !current.isObject()) return null;
            current = current.get(part);
        }
        return current;
    }

    private static void writePath(ObjectNode root, String path, JsonNode value) {
        String[] parts = splitPath(path);
        ObjectNode current = root;
        for (int i = 0; i < parts.length - 1; i++) {
            JsonNode child = current.get(parts[i]);
            if (child == null || child.isNull()) {
                ObjectNode next = MAPPER.createObjectNode();
                current.set(parts[i], next);
                current = next;
            } else if (child.isObject()) {
                current = (ObjectNode) child;
            } else {
                throw new IllegalArgumentException("mapping path conflicts at: " + parts[i]);
            }
        }
        current.set(parts[parts.length - 1], value);
    }

    private static String[] splitPath(String path) {
        if (path == null || path.isBlank())
            throw new IllegalArgumentException("mapping path is required");
        String trimmed = path.trim();
        if (trimmed.startsWith(".") || trimmed.endsWith(".") || trimmed.contains(".."))
            throw new IllegalArgumentException("mapping path is invalid: " + path);
        String[] parts = trimmed.split("\\.");
        for (String part : parts) {
            if (part.isBlank())
                throw new IllegalArgumentException("mapping path is invalid: " + path);
        }
        return parts;
    }

    private enum MappingOperation {
        COPY("copy"),
        CONST("const"),
        COALESCE("coalesce");

        private static final Map<String, MappingOperation> BY_WIRE_VALUE =
                Arrays.stream(values())
                        .collect(
                                Collectors.toUnmodifiableMap(
                                        MappingOperation::wireValue, Function.identity()));

        private final String wireValue;

        MappingOperation(String wireValue) {
            this.wireValue = wireValue;
        }

        private String wireValue() {
            return wireValue;
        }

        private static MappingOperation fromWireValue(String value) {
            MappingOperation operation = BY_WIRE_VALUE.get(value);
            if (operation == null)
                throw new IllegalArgumentException("unknown mapping op: " + value);
            return operation;
        }
    }
}
