package io.framework.core.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.search.SearchIndexAccess;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 本地文档检索：对 index 内文档 body 做大小写不敏感子串匹配（ADR-0134）。
 * 不是 Elasticsearch；证明 Runner 产生真实 hits，而非空转 COMPLETED。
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
        if (query == null)
            throw new IllegalArgumentException("query is required");
        if (indexes.findActive(query.indexId()).isEmpty())
            throw new IllegalStateException("index inactive: " + query.indexId());
        JsonNode request;
        try {
            request = mapper.readTree(
                query.queryJson() == null || query.queryJson().isBlank() ? "{}" : query.queryJson());
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid queryJson", exception);
        }
        String text = firstText(request, "q", "text", "query");
        if (text == null || text.isBlank())
            throw new IllegalArgumentException("queryJson requires q/text/query");
        int limit = request.path("limit").isIntegralNumber()
            ? Math.min(MAX_LIMIT, Math.max(1, request.path("limit").asInt()))
            : DEFAULT_LIMIT;
        String needle = text.trim().toLowerCase(Locale.ROOT);
        ArrayNode hits = mapper.createArrayNode();
        for (SearchIndexAccess.Document document : indexes.listDocuments(query.indexId(), 500)) {
            String hay = document.bodyJson() == null ? "" : document.bodyJson().toLowerCase(Locale.ROOT);
            if (!hay.contains(needle))
                continue;
            ObjectNode hit = mapper.createObjectNode();
            hit.put("documentId", document.documentId());
            hit.put("revision", document.revision());
            hits.add(hit);
            if (hits.size() >= limit)
                break;
        }
        ObjectNode result = mapper.createObjectNode();
        result.put("backend", "local");
        result.put("q", text.trim());
        result.put("total", hits.size());
        result.set("hits", hits);
        return result.toString();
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
