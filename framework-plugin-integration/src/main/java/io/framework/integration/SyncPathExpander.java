package io.framework.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Sync 模板 path/query 占位符展开：{@code {name}} 取自 request 顶层字段（ADR-0119/0123）。 */
final class SyncPathExpander {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z0-9_.-]+)}");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SyncPathExpander() {}

    static String expand(String template, String requestJson) {
        if (template == null || template.isBlank())
            throw new IllegalArgumentException("template is required");
        JsonNode request = readRequest(requestJson);
        return expandAgainst(template, request, "path");
    }

    static java.util.Map<String, String> expandQuery(String queryJson, String requestJson) {
        JsonNode queryNode;
        try {
            queryNode =
                    MAPPER.readTree(queryJson == null || queryJson.isBlank() ? "null" : queryJson);
        } catch (Exception exception) {
            throw new IllegalArgumentException("query must be a JSON object", exception);
        }
        if (queryNode == null || !queryNode.isObject())
            throw new IllegalArgumentException("query must be a JSON object");
        JsonNode request = readRequest(requestJson);
        java.util.Map<String, String> query = new java.util.LinkedHashMap<>();
        var fields = queryNode.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            if (entry.getKey() == null || entry.getKey().isBlank())
                throw new IllegalArgumentException("query key is required");
            JsonNode value = entry.getValue();
            if (value == null || value.isNull() || !value.isValueNode())
                throw new IllegalArgumentException("query values must be scalars");
            query.put(entry.getKey(), expandAgainst(value.asText(), request, "query"));
        }
        return query;
    }

    private static JsonNode readRequest(String requestJson) {
        try {
            JsonNode request =
                    MAPPER.readTree(
                            requestJson == null || requestJson.isBlank() ? "{}" : requestJson);
            if (!request.isObject())
                throw new IllegalArgumentException("requestJson must be a JSON object");
            return request;
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalArgumentException("requestJson must be JSON", exception);
        }
    }

    private static String expandAgainst(String template, JsonNode request, String kind) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuffer expanded = new StringBuffer();
        while (matcher.find()) {
            String key = matcher.group(1);
            JsonNode value = request.get(key);
            if (value == null || value.isNull() || !value.isValueNode())
                throw new IllegalArgumentException(
                        "request missing " + kind + " placeholder: " + key);
            matcher.appendReplacement(expanded, Matcher.quoteReplacement(value.asText()));
        }
        matcher.appendTail(expanded);
        return expanded.toString();
    }
}
