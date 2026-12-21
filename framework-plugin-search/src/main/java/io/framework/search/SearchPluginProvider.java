package io.framework.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.search.SearchIndexAccess;
import io.framework.api.security.AuthenticatedContext;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 搜索：索引目录 + 查询受理（ADR-0048/0054/0080）。
 */
public final class SearchPluginProvider implements FrameworkPluginProvider {
    public static final String PLUGIN_ID = "io.framework.search";

    public static final String INDEX_CONTRIBUTION_KEY = "index";
    public static final String INDEX_NODE_TYPE = "APP.io.framework.search/INDEX";
    public static final String ACTION_INDEX_LIST = "search.index.list";
    public static final String ACTION_INDEX_GET = "search.index.get";
    public static final String ACTION_INDEX_CREATE = "search.index.create";
    public static final String ACTION_INDEX_UPDATE = "search.index.update";
    public static final String ACTION_INDEX_DISABLE = "search.index.disable";
    public static final String ACTION_QUERY_ACCEPT = "search.query.accept";
    public static final String ACTION_QUERY_GET = "search.query.get";

    public static final String SERVICE_INDEX = "framework.search.index";

    private final ObjectMapper mapper = new ObjectMapper();
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        return List.of(new NodeContribution(INDEX_CONTRIBUTION_KEY, Map.of(
            ACTION_INDEX_LIST, this::listIndexes,
            ACTION_INDEX_GET, this::getIndex,
            ACTION_INDEX_CREATE, this::createIndex,
            ACTION_INDEX_UPDATE, this::updateIndex,
            ACTION_INDEX_DISABLE, this::disableIndex,
            ACTION_QUERY_ACCEPT, this::acceptQuery,
            ACTION_QUERY_GET, this::getQuery)));
    }

    private JsonNode listIndexes(JsonNode input, AuthenticatedContext context) {
        List<IndexView> items = indexes().listActive().stream().map(IndexView::from).toList();
        return mapper.valueToTree(new IndexListResponse(items));
    }

    private JsonNode getIndex(JsonNode input, AuthenticatedContext context) {
        IndexGetRequest request = read(input, IndexGetRequest.class);
        return indexes().find(request.indexId())
            .<JsonNode>map(index -> mapper.valueToTree(IndexGetResponse.found(index)))
            .orElseGet(() -> mapper.valueToTree(IndexGetResponse.missing()));
    }

    private JsonNode createIndex(JsonNode input, AuthenticatedContext context) {
        IndexCreateRequest request = read(input, IndexCreateRequest.class);
        return mapper.valueToTree(IndexView.from(indexes().create(
            request.indexId(), request.displayName())));
    }

    private JsonNode updateIndex(JsonNode input, AuthenticatedContext context) {
        IndexUpdateRequest request = read(input, IndexUpdateRequest.class);
        return mapper.valueToTree(IndexView.from(indexes().update(
            request.indexId(), request.displayName(), request.expectedRevision())));
    }

    private JsonNode disableIndex(JsonNode input, AuthenticatedContext context) {
        IndexDisableRequest request = read(input, IndexDisableRequest.class);
        return mapper.valueToTree(IndexView.from(indexes().disable(
            request.indexId(), request.expectedRevision())));
    }

    private JsonNode acceptQuery(JsonNode input, AuthenticatedContext context) {
        QueryAcceptRequest request = read(input, QueryAcceptRequest.class);
        if (indexes().findActive(request.indexId()).isEmpty())
            throw new IllegalArgumentException("indexId not found or inactive");
        String queryId = request.queryId() == null || request.queryId().isBlank()
            ? "q_" + UUID.randomUUID()
            : request.queryId();
        String queryJson = request.query() == null || request.query().isNull()
            ? "{}"
            : request.query().toString();
        SearchIndexAccess.Query stored = indexes().appendAccepted(queryId, request.indexId(), queryJson);
        return mapper.valueToTree(new QueryAcceptResponse(
            true, stored.queryId(), stored.indexId(), stored.status()));
    }

    private JsonNode getQuery(JsonNode input, AuthenticatedContext context) {
        QueryGetRequest request = read(input, QueryGetRequest.class);
        return indexes().findQuery(request.queryId())
            .<JsonNode>map(query -> mapper.valueToTree(QueryGetResponse.found(query)))
            .orElseGet(() -> mapper.valueToTree(QueryGetResponse.missing()));
    }

    private SearchIndexAccess indexes() {
        return pluginContext.service(SERVICE_INDEX, SearchIndexAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record IndexView(
        String indexId,
        String displayName,
        String status,
        long revision
    ) {
        static IndexView from(SearchIndexAccess.Index index) {
            return new IndexView(
                index.indexId(),
                index.displayName(),
                index.status(),
                index.revision());
        }
    }

    private record IndexListResponse(List<IndexView> items) {}
    private record IndexGetRequest(String indexId) {}
    private record IndexGetResponse(
        boolean found,
        String indexId,
        String displayName,
        String status,
        Long revision
    ) {
        static IndexGetResponse found(SearchIndexAccess.Index index) {
            return new IndexGetResponse(true, index.indexId(), index.displayName(),
                index.status(), index.revision());
        }

        static IndexGetResponse missing() {
            return new IndexGetResponse(false, null, null, null, null);
        }
    }

    private record IndexCreateRequest(String indexId, String displayName) {}
    private record IndexUpdateRequest(String indexId, String displayName, long expectedRevision) {}
    private record IndexDisableRequest(String indexId, long expectedRevision) {}

    private record QueryAcceptRequest(String queryId, String indexId, JsonNode query) {}
    private record QueryAcceptResponse(
        boolean accepted, String queryId, String indexId, String status
    ) {}
    private record QueryGetRequest(String queryId) {}
    private record QueryGetResponse(
        boolean found,
        String queryId,
        String indexId,
        String queryJson,
        String status,
        Long revision
    ) {
        static QueryGetResponse found(SearchIndexAccess.Query query) {
            return new QueryGetResponse(true, query.queryId(), query.indexId(),
                query.queryJson(), query.status(), query.revision());
        }

        static QueryGetResponse missing() {
            return new QueryGetResponse(false, null, null, null, null, null);
        }
    }
}
