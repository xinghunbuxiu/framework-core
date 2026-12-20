package io.framework.api.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 声明式 Sync 字段映射（ADR-0120/0121）：copy / const / coalesce；缺路径 fail closed。
 * Host LOCAL INBOUND 与插件 OUTBOUND execute 共用。
 */
public final class SyncFieldMapper {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SyncFieldMapper() {}

    public static ObjectNode apply(String sourceJson, JsonNode rules) {
        if (rules == null || !rules.isArray())
            throw new IllegalArgumentException("mapping rules must be a JSON array");
        JsonNode source;
        try {
            source = MAPPER.readTree(sourceJson == null || sourceJson.isBlank() ? "{}" : sourceJson);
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
        if (!spec.has("request") || !spec.get("request").isArray())
            throw new IllegalArgumentException("mapping spec.request must be an array");
        if (!spec.has("response") || !spec.get("response").isArray())
            throw new IllegalArgumentException("mapping spec.response must be an array");
        for (JsonNode rule : spec.get("request"))
            validateRuleShape(rule);
        for (JsonNode rule : spec.get("response"))
            validateRuleShape(rule);
    }

    private static void validateRuleShape(JsonNode rule) {
        if (rule == null || !rule.isObject())
            throw new IllegalArgumentException("mapping rule must be an object");
        String op = text(rule, "op");
        if (!"copy".equals(op) && !"const".equals(op) && !"coalesce".equals(op))
            throw new IllegalArgumentException("unknown mapping op: " + op);
        text(rule, "to");
        if ("copy".equals(op))
            text(rule, "from");
        if ("const".equals(op) && !rule.has("value"))
            throw new IllegalArgumentException("mapping const requires value");
        if ("coalesce".equals(op)) {
            JsonNode fromNode = rule.get("from");
            if (fromNode == null || !fromNode.isArray() || fromNode.isEmpty())
                throw new IllegalArgumentException("mapping coalesce requires non-empty from array");
            for (JsonNode pathNode : fromNode) {
                if (pathNode == null || !pathNode.isTextual() || pathNode.asText().isBlank())
                    throw new IllegalArgumentException("mapping coalesce from entries must be paths");
            }
        }
    }

    private static void applyRule(JsonNode source, ObjectNode target, JsonNode rule) {
        validateRuleShape(rule);
        String op = text(rule, "op");
        if ("copy".equals(op)) {
            String from = text(rule, "from");
            String to = text(rule, "to");
            JsonNode value = readPath(source, from);
            if (value == null)
                throw new IllegalArgumentException("mapping copy missing path: " + from);
            writePath(target, to, value.deepCopy());
        } else if ("const".equals(op)) {
            writePath(target, text(rule, "to"), rule.get("value").deepCopy());
        } else if ("coalesce".equals(op)) {
            JsonNode chosen = null;
            for (JsonNode pathNode : rule.get("from")) {
                JsonNode value = readPath(source, pathNode.asText());
                if (value != null && !value.isNull()) {
                    chosen = value;
                    break;
                }
            }
            if (chosen == null)
                throw new IllegalArgumentException("mapping coalesce matched no path");
            writePath(target, text(rule, "to"), chosen.deepCopy());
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
            if (current == null || !current.isObject())
                return null;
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
}
