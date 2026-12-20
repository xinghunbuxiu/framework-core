package io.framework.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sync 模板 path 占位符展开：{@code {name}} 取自 request 顶层字段（ADR-0119）。
 */
final class SyncPathExpander {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z0-9_.-]+)}");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SyncPathExpander() {}

    static String expand(String path, String requestJson) {
        if (path == null || path.isBlank())
            throw new IllegalArgumentException("path is required");
        JsonNode request;
        try {
            request = MAPPER.readTree(requestJson == null || requestJson.isBlank() ? "{}" : requestJson);
        } catch (Exception exception) {
            throw new IllegalArgumentException("requestJson must be JSON", exception);
        }
        if (!request.isObject())
            throw new IllegalArgumentException("requestJson must be a JSON object");
        Matcher matcher = PLACEHOLDER.matcher(path);
        StringBuffer expanded = new StringBuffer();
        while (matcher.find()) {
            String key = matcher.group(1);
            JsonNode value = request.get(key);
            if (value == null || value.isNull() || !value.isValueNode())
                throw new IllegalArgumentException("request missing path placeholder: " + key);
            matcher.appendReplacement(expanded, Matcher.quoteReplacement(value.asText()));
        }
        matcher.appendTail(expanded);
        return expanded.toString();
    }
}
