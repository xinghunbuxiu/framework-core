package io.framework.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.organization.OrganizationDirectoryAccess;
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
 * 搜索：索引 + 文档 + 查询受理（ADR-0048/0054/0080/0134/0142/0167）。 Gate Action 授权 ≠ DataScope；query.unitId 时须
 * resolveAllowed。
 */
public final class SearchPluginProvider implements FrameworkPluginProvider {
    @Override
    public java.util.Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of(
                io.framework.search.internal.SearchPluginRuntimeConfiguration.class);
    }

    public static final String PLUGIN_ID = "io.framework.search";

    public static final String INDEX_CONTRIBUTION_KEY = "index";
    public static final String INDEX_NODE_TYPE = "APP.io.framework.search/INDEX";
    public static final String ACTION_INDEX_LIST = "search.index.list";
    public static final String ACTION_INDEX_GET = "search.index.get";
    public static final String ACTION_INDEX_CREATE = "search.index.create";
    public static final String ACTION_INDEX_UPDATE = "search.index.update";
    public static final String ACTION_INDEX_DISABLE = "search.index.disable";
    public static final String ACTION_DOCUMENT_UPSERT = "search.document.upsert";
    public static final String ACTION_DOCUMENT_DELETE = "search.document.delete";
    public static final String ACTION_DOCUMENT_LIST = "search.document.list";
    public static final String ACTION_QUERY_ACCEPT = "search.query.accept";
    public static final String ACTION_QUERY_GET = "search.query.get";

    public static final String SERVICE_INDEX = "framework.search.index";
    public static final String SERVICE_ORGANIZATION = "framework.organization.directory";

    private final ObjectMapper mapper = new ObjectMapper();
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        return List.of(
                new NodeContribution(
                        INDEX_CONTRIBUTION_KEY,
                        Map.of(
                                ACTION_INDEX_LIST, this::listIndexes,
                                ACTION_INDEX_GET, this::getIndex,
                                ACTION_INDEX_CREATE, this::createIndex,
                                ACTION_INDEX_UPDATE, this::updateIndex,
                                ACTION_INDEX_DISABLE, this::disableIndex,
                                ACTION_DOCUMENT_UPSERT, this::upsertDocument,
                                ACTION_DOCUMENT_DELETE, this::deleteDocument,
                                ACTION_DOCUMENT_LIST, this::listDocuments,
                                ACTION_QUERY_ACCEPT, this::acceptQuery,
                                ACTION_QUERY_GET, this::getQuery)));
    }

    private JsonNode listIndexes(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        List<IndexView> items = indexes().listActive(owner).stream().map(IndexView::from).toList();
        return mapper.valueToTree(new IndexListResponse(items));
    }

    private JsonNode getIndex(JsonNode input, AuthenticatedContext context) {
        IndexGetRequest request = read(input, IndexGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return indexes()
                .find(request.indexId(), owner)
                .<JsonNode>map(index -> mapper.valueToTree(IndexGetResponse.found(index)))
                .orElseGet(() -> mapper.valueToTree(IndexGetResponse.missing()));
    }

    private JsonNode createIndex(JsonNode input, AuthenticatedContext context) {
        IndexCreateRequest request = read(input, IndexCreateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                IndexView.from(indexes().create(request.indexId(), request.displayName(), owner)));
    }

    private JsonNode updateIndex(JsonNode input, AuthenticatedContext context) {
        IndexUpdateRequest request = read(input, IndexUpdateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                IndexView.from(
                        indexes()
                                .update(
                                        request.indexId(),
                                        request.displayName(),
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode disableIndex(JsonNode input, AuthenticatedContext context) {
        IndexDisableRequest request = read(input, IndexDisableRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                IndexView.from(
                        indexes().disable(request.indexId(), request.expectedRevision(), owner)));
    }

    private JsonNode upsertDocument(JsonNode input, AuthenticatedContext context) {
        DocumentUpsertRequest request = read(input, DocumentUpsertRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        String bodyJson =
                request.body() == null || request.body().isNull()
                        ? "{}"
                        : request.body().toString();
        return mapper.valueToTree(
                DocumentView.from(
                        indexes()
                                .upsertDocument(
                                        request.indexId(), request.documentId(), owner, bodyJson)));
    }

    private JsonNode deleteDocument(JsonNode input, AuthenticatedContext context) {
        DocumentDeleteRequest request = read(input, DocumentDeleteRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        boolean deleted = indexes().deleteDocument(request.indexId(), request.documentId(), owner);
        return mapper.valueToTree(new DocumentDeleteResponse(deleted));
    }

    private JsonNode listDocuments(JsonNode input, AuthenticatedContext context) {
        DocumentListRequest request = read(input, DocumentListRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        int limit = request.limit() == null ? 50 : request.limit();
        List<DocumentView> items =
                indexes().listDocuments(request.indexId(), owner, limit).stream()
                        .map(DocumentView::from)
                        .toList();
        return mapper.valueToTree(new DocumentListResponse(items));
    }

    private JsonNode acceptQuery(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        QueryAcceptRequest request = read(input, QueryAcceptRequest.class);
        if (indexes().findActive(request.indexId(), owner).isEmpty())
            throw new IllegalArgumentException("indexId not found or inactive");
        JsonNode query =
                request.query() == null || request.query().isNull()
                        ? mapper.createObjectNode()
                        : request.query();
        requireDataScopeIfUnitClaimed(query, context);
        String queryId =
                request.queryId() == null || request.queryId().isBlank()
                        ? "q_" + UUID.randomUUID()
                        : request.queryId();
        SearchIndexAccess.Query stored =
                indexes().appendAccepted(queryId, request.indexId(), owner, query.toString());
        return mapper.valueToTree(
                new QueryAcceptResponse(true, stored.queryId(), stored.indexId(), stored.status()));
    }

    /**
     * 当 query 声明 {@code unitId} 时，须经 Organization DataScope 允许（ADR-0142）。 无 unitId
     * 时保持向后兼容（不强制组织插件）。
     */
    void requireDataScopeIfUnitClaimed(JsonNode query, AuthenticatedContext context) {
        String unitId = textField(query, "unitId");
        if (unitId == null) return;
        String humanRef = textField(query, "humanRef");
        if (humanRef == null && context != null && context.humanNodeId() != null)
            humanRef = context.humanNodeId().toString();
        if (humanRef == null)
            throw new IllegalArgumentException("humanRef is required when query.unitId is set");
        OrganizationDirectoryAccess directory;
        try {
            directory =
                    pluginContext.service(SERVICE_ORGANIZATION, OrganizationDirectoryAccess.class);
        } catch (RuntimeException exception) {
            throw new IllegalStateException(
                    "query.unitId requires framework.organization.directory "
                            + "(BLOCKED until io.framework.organization ACTIVE)",
                    exception);
        }
        if (!directory.resolveAllowed(humanRef, unitId))
            throw new IllegalArgumentException("DataScope denied for unitId=" + unitId);
    }

    private static String textField(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) return null;
        String value = node.get(field).asText();
        return value == null || value.isBlank() ? null : value.trim();
    }

    private JsonNode getQuery(JsonNode input, AuthenticatedContext context) {
        QueryGetRequest request = read(input, QueryGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return indexes()
                .findQuery(request.queryId(), owner)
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
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record IndexView(String indexId, String displayName, String status, long revision) {
        static IndexView from(SearchIndexAccess.Index index) {
            return new IndexView(
                    index.indexId(), index.displayName(), index.status(), index.revision());
        }
    }

    private record DocumentView(String indexId, String documentId, String bodyJson, long revision) {
        static DocumentView from(SearchIndexAccess.Document document) {
            return new DocumentView(
                    document.indexId(),
                    document.documentId(),
                    document.bodyJson(),
                    document.revision());
        }
    }

    private record IndexListResponse(List<IndexView> items) {}

    private record DocumentListResponse(List<DocumentView> items) {}

    private record DocumentDeleteResponse(boolean deleted) {}

    private record IndexGetRequest(String indexId) {}

    private record IndexGetResponse(
            boolean found, String indexId, String displayName, String status, Long revision) {
        static IndexGetResponse found(SearchIndexAccess.Index index) {
            return new IndexGetResponse(
                    true, index.indexId(), index.displayName(), index.status(), index.revision());
        }

        static IndexGetResponse missing() {
            return new IndexGetResponse(false, null, null, null, null);
        }
    }

    private record IndexCreateRequest(String indexId, String displayName) {}

    private record IndexUpdateRequest(String indexId, String displayName, long expectedRevision) {}

    private record IndexDisableRequest(String indexId, long expectedRevision) {}

    private record DocumentUpsertRequest(String indexId, String documentId, JsonNode body) {}

    private record DocumentDeleteRequest(String indexId, String documentId) {}

    private record DocumentListRequest(String indexId, Integer limit) {}

    private record QueryAcceptRequest(String queryId, String indexId, JsonNode query) {}

    private record QueryAcceptResponse(
            boolean accepted, String queryId, String indexId, String status) {}

    private record QueryGetRequest(String queryId) {}

    private record QueryGetResponse(
            boolean found,
            String queryId,
            String indexId,
            String queryJson,
            String status,
            String resultJson,
            String lastError,
            Long revision) {
        static QueryGetResponse found(SearchIndexAccess.Query query) {
            return new QueryGetResponse(
                    true,
                    query.queryId(),
                    query.indexId(),
                    query.queryJson(),
                    query.status(),
                    query.resultJson(),
                    query.lastError(),
                    query.revision());
        }

        static QueryGetResponse missing() {
            return new QueryGetResponse(false, null, null, null, null, null, null, null);
        }
    }
}
