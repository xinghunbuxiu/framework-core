package io.framework.search.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.search.SearchIndexAccess;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * 本地文档检索：对 index 内文档 body 做大小写不敏感子串匹配（ADR-0134/0153）。 不是 Elasticsearch；证明 Runner 产生真实 hits，而非空转
 * COMPLETED。
 */
@Component
public class SearchQueryExecutor {
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final SearchIndexAccess indexes;
    private final ObjectMapper mapper;

    public SearchQueryExecutor(SearchIndexService indexes, ObjectMapper mapper) {
        this.indexes = indexes;
        this.mapper = mapper;
    }

    public String execute(SearchIndexAccess.Query query) {
        if (query == null) throw new IllegalArgumentException("query is required");
        if (indexes.findActive(query.indexId(), query.ownerAppCode()).isEmpty())
            throw new IllegalStateException("index inactive: " + query.indexId());
        JsonNode request;
        try {
            request =
                    mapper.readTree(
                            query.queryJson() == null || query.queryJson().isBlank()
                                    ? "{}"
                                    : query.queryJson());
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Invalid queryJson", exception);
        }
        String text = firstText(request, "q", "text", "query");
        if (text == null || text.isBlank())
            throw new IllegalArgumentException("queryJson requires q/text/query");
        int limit =
                request.path("limit").isIntegralNumber()
                        ? Math.min(MAX_LIMIT, Math.max(1, request.path("limit").asInt()))
                        : DEFAULT_LIMIT;
        String scopeUnitId = firstText(request, "unitId");
        String needle = text.trim().toLowerCase(Locale.ROOT);
        ArrayNode hits = mapper.createArrayNode();
        for (SearchIndexAccess.Document document :
                indexes.listDocuments(query.indexId(), query.ownerAppCode(), 500)) {
            if (scopeUnitId != null && !documentMatchesUnit(document.bodyJson(), scopeUnitId))
                continue;
            String hay =
                    document.bodyJson() == null ? "" : document.bodyJson().toLowerCase(Locale.ROOT);
            if (!hay.contains(needle)) continue;
            ObjectNode hit = mapper.createObjectNode();
            hit.put("documentId", document.documentId());
            hit.put("revision", document.revision());
            hits.add(hit);
            if (hits.size() >= limit) break;
        }
        ObjectNode result = mapper.createObjectNode();
        result.put("backend", "local");
        result.put("q", text.trim());
        if (scopeUnitId != null) result.put("unitId", scopeUnitId);
        result.put("total", hits.size());
        result.set("hits", hits);
        return result.toString();
    }

    /** 有 scope 时：body 顶层 {@code unitId} 必须等于声明值；缺字段或非 JSON → 排除（fail closed）。 */
    private boolean documentMatchesUnit(String bodyJson, String unitId) {
        if (bodyJson == null || bodyJson.isBlank()) return false;
        try {
            JsonNode body = mapper.readTree(bodyJson);
            JsonNode value = body.get("unitId");
            return value != null && value.isTextual() && unitId.equals(value.asText());
        } catch (JsonProcessingException exception) {
            return false;
        }
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value != null && value.isTextual() && !value.asText().isBlank())
                return value.asText();
        }
        return null;
    }
}
