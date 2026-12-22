package io.framework.search;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.organization.OrganizationDirectoryAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.search.SearchIndexAccess;
import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchPluginProviderTest {
    private final SearchPluginProvider provider = new SearchPluginProvider();
    private final InMemoryIndexes indexes = new InMemoryIndexes();
    private final InMemoryDirectory directory = new InMemoryDirectory();
    private final PluginContext context = new PluginContext() {
        @Override
        @SuppressWarnings("unchecked")
        public <T> T service(String serviceId, Class<T> serviceContract) {
            if (SearchPluginProvider.SERVICE_INDEX.equals(serviceId))
                return (T) indexes;
            if (SearchPluginProvider.SERVICE_ORGANIZATION.equals(serviceId))
                return (T) directory;
            throw new IllegalStateException("unexpected " + serviceId);
        }

        @Override public Map<String, String> configuration() { return Map.of(); }
    };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @Test
    void contributesIndexNode() {
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, Function.identity()));
        Map<?, ?> handlers = byKey.get(SearchPluginProvider.INDEX_CONTRIBUTION_KEY).handlers();
        assertTrue(handlers.containsKey(SearchPluginProvider.ACTION_INDEX_CREATE));
        assertTrue(handlers.containsKey(SearchPluginProvider.ACTION_DOCUMENT_UPSERT));
        assertTrue(handlers.containsKey(SearchPluginProvider.ACTION_QUERY_ACCEPT));
    }

    @Test
    void createsListsUpdatesAndDisablesIndexes() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created = handlers.get(SearchPluginProvider.ACTION_INDEX_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("indexId", "demo.products")
                .put("displayName", "Products"), auth);
        assertEquals("ACTIVE", created.path("status").asText());

        var listed = handlers.get(SearchPluginProvider.ACTION_INDEX_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var updated = handlers.get(SearchPluginProvider.ACTION_INDEX_UPDATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("indexId", "demo.products")
                .put("displayName", "Products v2")
                .put("expectedRevision", 1), auth);
        assertEquals("Products v2", updated.path("displayName").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled = handlers.get(SearchPluginProvider.ACTION_INDEX_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("indexId", "demo.products")
                .put("expectedRevision", 2), auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertFalse(handlers.get(SearchPluginProvider.ACTION_INDEX_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("indexId", "missing"), auth)
            .path("found").asBoolean());
    }

    @Test
    void upsertsDocumentsAndAcceptsQueries() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(SearchPluginProvider.ACTION_INDEX_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("indexId", "demo.products")
                .put("displayName", "Products"), auth);
        var doc = handlers.get(SearchPluginProvider.ACTION_DOCUMENT_UPSERT)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("indexId", "demo.products")
                .put("documentId", "doc_1")
                .set("body", JsonNodeFactory.instance.objectNode().put("title", "shoes")), auth);
        assertEquals("doc_1", doc.path("documentId").asText());

        var accepted = handlers.get(SearchPluginProvider.ACTION_QUERY_ACCEPT)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("queryId", "q_001")
                .put("indexId", "demo.products")
                .set("query", JsonNodeFactory.instance.objectNode().put("q", "shoes")), auth);
        assertTrue(accepted.path("accepted").asBoolean());
        assertEquals("ACCEPTED", accepted.path("status").asText());

        var listed = handlers.get(SearchPluginProvider.ACTION_DOCUMENT_LIST)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("indexId", "demo.products")
                .put("limit", 10), auth);
        assertEquals(1, listed.path("items").size());
    }

    @Test
    void rejectsAcceptOnInactiveIndex() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(SearchPluginProvider.ACTION_INDEX_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("indexId", "demo.disabled")
                .put("displayName", "Disabled"), auth);
        handlers.get(SearchPluginProvider.ACTION_INDEX_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("indexId", "demo.disabled")
                .put("expectedRevision", 1), auth);
        assertThrows(IllegalArgumentException.class, () ->
            handlers.get(SearchPluginProvider.ACTION_QUERY_ACCEPT)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("indexId", "demo.disabled"), auth));
    }

    @Test
    void acceptsQueryWithUnitIdWhenDataScopeAllows() {
        directory.allow("human-alice", "unit.store.a");
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(SearchPluginProvider.ACTION_INDEX_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("indexId", "demo.products")
                .put("displayName", "Products"), auth);

        var accepted = handlers.get(SearchPluginProvider.ACTION_QUERY_ACCEPT)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("queryId", "q_scope_ok")
                .put("indexId", "demo.products")
                .set("query", JsonNodeFactory.instance.objectNode()
                    .put("q", "shoes")
                    .put("unitId", "unit.store.a")
                    .put("humanRef", "human-alice")), auth);
        assertTrue(accepted.path("accepted").asBoolean());
    }

    @Test
    void deniesQueryWithUnitIdWhenDataScopeRejects() {
        directory.allow("human-alice", "unit.store.a");
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(SearchPluginProvider.ACTION_INDEX_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("indexId", "demo.products")
                .put("displayName", "Products"), auth);

        assertThrows(IllegalArgumentException.class, () ->
            handlers.get(SearchPluginProvider.ACTION_QUERY_ACCEPT)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("queryId", "q_scope_deny")
                    .put("indexId", "demo.products")
                    .set("query", JsonNodeFactory.instance.objectNode()
                        .put("q", "shoes")
                        .put("unitId", "unit.store.b")
                        .put("humanRef", "human-alice")), auth));
    }

    private static final class InMemoryIndexes implements SearchIndexAccess {
        private final ConcurrentHashMap<String, Index> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Document> documents = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Query> queries = new ConcurrentHashMap<>();

        @Override
        public Index create(String indexId, String displayName) {
            Index index = new Index(indexId, displayName, "ACTIVE", 1L,
                OffsetDateTime.now(ZoneOffset.UTC), OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(indexId, index);
            return index;
        }

        @Override
        public Index update(String indexId, String displayName, long expectedRevision) {
            Index current = rows.get(indexId);
            Index next = new Index(current.indexId(), displayName,
                "ACTIVE", expectedRevision + 1, current.createdAt(), OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(indexId, next);
            return next;
        }

        @Override
        public Index disable(String indexId, long expectedRevision) {
            Index current = rows.get(indexId);
            Index next = new Index(current.indexId(), current.displayName(),
                "DISABLED", expectedRevision + 1, current.createdAt(), OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(indexId, next);
            return next;
        }

        @Override
        public List<Index> listActive() {
            return rows.values().stream().filter(index -> "ACTIVE".equals(index.status())).toList();
        }

        @Override
        public Optional<Index> find(String indexId) {
            return Optional.ofNullable(rows.get(indexId));
        }

        @Override
        public Optional<Index> findActive(String indexId) {
            return find(indexId).filter(index -> "ACTIVE".equals(index.status()));
        }

        @Override
        public Document upsertDocument(String indexId, String documentId, String bodyJson) {
            String key = indexId + "/" + documentId;
            Document current = documents.get(key);
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            Document next = current == null
                ? new Document(indexId, documentId, bodyJson, 1L, now, now)
                : new Document(indexId, documentId, bodyJson, current.revision() + 1, current.createdAt(), now);
            documents.put(key, next);
            return next;
        }

        @Override
        public boolean deleteDocument(String indexId, String documentId) {
            return documents.remove(indexId + "/" + documentId) != null;
        }

        @Override
        public Optional<Document> findDocument(String indexId, String documentId) {
            return Optional.ofNullable(documents.get(indexId + "/" + documentId));
        }

        @Override
        public List<Document> listDocuments(String indexId, int limit) {
            return documents.values().stream()
                .filter(document -> document.indexId().equals(indexId))
                .limit(limit)
                .toList();
        }

        @Override
        public Query appendAccepted(String queryId, String indexId, String queryJson) {
            Query query = new Query(queryId, indexId, queryJson, "ACCEPTED",
                null, null, 1L, OffsetDateTime.now(ZoneOffset.UTC), OffsetDateTime.now(ZoneOffset.UTC));
            queries.put(queryId, query);
            return query;
        }

        @Override
        public Optional<Query> findQuery(String queryId) {
            return Optional.ofNullable(queries.get(queryId));
        }

        @Override
        public List<Query> listAccepted(int limit) {
            return queries.values().stream()
                .filter(query -> "ACCEPTED".equals(query.status()))
                .limit(limit)
                .toList();
        }

        @Override
        public Query markCompleted(String queryId, long expectedRevision, String resultJson) {
            Query current = queries.get(queryId);
            Query next = new Query(current.queryId(), current.indexId(), current.queryJson(),
                "COMPLETED", resultJson, null, expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now(ZoneOffset.UTC));
            queries.put(queryId, next);
            return next;
        }

        @Override
        public Query markFailed(String queryId, long expectedRevision, String error) {
            Query current = queries.get(queryId);
            Query next = new Query(current.queryId(), current.indexId(), current.queryJson(),
                "FAILED", null, error, expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now(ZoneOffset.UTC));
            queries.put(queryId, next);
            return next;
        }
    }

    private static final class InMemoryDirectory implements OrganizationDirectoryAccess {
        private final Set<String> allowed = ConcurrentHashMap.newKeySet();

        void allow(String humanRef, String unitId) {
            allowed.add(humanRef + "|" + unitId);
        }

        @Override
        public boolean resolveAllowed(String humanRef, String unitId) {
            return allowed.contains(humanRef + "|" + unitId);
        }

        @Override public Unit create(String unitId, String unitKind, String displayName, String parentUnitId) {
            throw new UnsupportedOperationException();
        }
        @Override public Unit update(String unitId, String displayName, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public Unit disable(String unitId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public Unit bindFrameworkNode(String unitId, String frameworkNodeId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public Unit clearFrameworkNode(String unitId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public Unit materializeParentRelation(String unitId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public List<Unit> listActive(String parentUnitId, String unitKind) {
            return List.of();
        }
        @Override public Optional<Unit> findActive(String unitId) {
            return Optional.empty();
        }
        @Override public Optional<Unit> findAny(String unitId) {
            return Optional.empty();
        }
        @Override public Member bindMember(String memberId, String humanRef, String unitId) {
            throw new UnsupportedOperationException();
        }
        @Override public Member disableMember(String memberId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public Optional<Member> findMember(String memberId) {
            return Optional.empty();
        }
        @Override public List<Member> listMembers(String humanRefOrNull, String unitIdOrNull) {
            return List.of();
        }
        @Override public DataScope setDataScope(
            String scopeId, String memberId, String scopeKind, String unitIdsJson
        ) {
            throw new UnsupportedOperationException();
        }
        @Override public Optional<DataScope> findActiveDataScope(String memberId) {
            return Optional.empty();
        }
        @Override public List<String> listAllowedUnits(String humanRef) {
            return List.of();
        }
    }
}
