package io.framework.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.app.AppScope;
import io.framework.api.app.CallerApps;
import io.framework.api.organization.OrganizationDirectoryAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.search.SearchIndexAccess;
import io.framework.api.security.AuthenticatedContext;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SearchPluginProviderTest {
    private final SearchPluginProvider provider = new SearchPluginProvider();
    private final InMemoryIndexes indexes = new InMemoryIndexes();
    private final InMemoryDirectory directory = new InMemoryDirectory();
    private final PluginContext context =
            new PluginContext() {
                @Override
                @SuppressWarnings("unchecked")
                public <T> T service(String serviceId, Class<T> serviceContract) {
                    if (SearchPluginProvider.SERVICE_INDEX.equals(serviceId)) return (T) indexes;
                    if (SearchPluginProvider.SERVICE_ORGANIZATION.equals(serviceId))
                        return (T) directory;
                    throw new IllegalStateException("unexpected " + serviceId);
                }

                @Override
                public Map<String, String> configuration() {
                    return Map.of();
                }
            };
    private final AuthenticatedContext auth =
            new AuthenticatedContext(
                    null,
                    null,
                    null,
                    Map.of(
                            CallerApps.ATTR_APP_NODE_ID,
                            UUID.fromString("aaaaaaaa-aaaa-bbbb-cccc-dddddddddddd").toString(),
                            CallerApps.ATTR_APP_CODE,
                            "demo.app"));

    @BeforeEach
    void enterAppScope() {
        AppScope.enter(auth);
    }

    @AfterEach
    void clearAppScope() {
        AppScope.clear();
    }

    @Test
    void contributesIndexNode() {
        Map<String, NodeContribution> byKey =
                provider.contribute(context).stream()
                        .collect(
                                Collectors.toMap(
                                        NodeContribution::contributionKey, Function.identity()));
        Map<?, ?> handlers = byKey.get(SearchPluginProvider.INDEX_CONTRIBUTION_KEY).handlers();
        assertTrue(handlers.containsKey(SearchPluginProvider.ACTION_INDEX_CREATE));
        assertTrue(handlers.containsKey(SearchPluginProvider.ACTION_DOCUMENT_UPSERT));
        assertTrue(handlers.containsKey(SearchPluginProvider.ACTION_QUERY_ACCEPT));
    }

    @Test
    void createsListsUpdatesAndDisablesIndexes() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created =
                handlers.get(SearchPluginProvider.ACTION_INDEX_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("indexId", "demo.products")
                                        .put("displayName", "Products"),
                                auth);
        assertEquals("ACTIVE", created.path("status").asText());

        var listed =
                handlers.get(SearchPluginProvider.ACTION_INDEX_LIST)
                        .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var updated =
                handlers.get(SearchPluginProvider.ACTION_INDEX_UPDATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("indexId", "demo.products")
                                        .put("displayName", "Products v2")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals("Products v2", updated.path("displayName").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled =
                handlers.get(SearchPluginProvider.ACTION_INDEX_DISABLE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("indexId", "demo.products")
                                        .put("expectedRevision", 2),
                                auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertFalse(
                handlers.get(SearchPluginProvider.ACTION_INDEX_GET)
                        .handle(
                                JsonNodeFactory.instance.objectNode().put("indexId", "missing"),
                                auth)
                        .path("found")
                        .asBoolean());
    }

    @Test
    void upsertsDocumentsAndAcceptsQueries() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(SearchPluginProvider.ACTION_INDEX_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("indexId", "demo.products")
                                .put("displayName", "Products"),
                        auth);
        var doc =
                handlers.get(SearchPluginProvider.ACTION_DOCUMENT_UPSERT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("indexId", "demo.products")
                                        .put("documentId", "doc_1")
                                        .set(
                                                "body",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("title", "shoes")),
                                auth);
        assertEquals("doc_1", doc.path("documentId").asText());

        var accepted =
                handlers.get(SearchPluginProvider.ACTION_QUERY_ACCEPT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("queryId", "q_001")
                                        .put("indexId", "demo.products")
                                        .set(
                                                "query",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("q", "shoes")),
                                auth);
        assertTrue(accepted.path("accepted").asBoolean());
        assertEquals("ACCEPTED", accepted.path("status").asText());

        var listed =
                handlers.get(SearchPluginProvider.ACTION_DOCUMENT_LIST)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("indexId", "demo.products")
                                        .put("limit", 10),
                                auth);
        assertEquals(1, listed.path("items").size());
    }

    @Test
    void rejectsAcceptOnInactiveIndex() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(SearchPluginProvider.ACTION_INDEX_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("indexId", "demo.disabled")
                                .put("displayName", "Disabled"),
                        auth);
        handlers.get(SearchPluginProvider.ACTION_INDEX_DISABLE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("indexId", "demo.disabled")
                                .put("expectedRevision", 1),
                        auth);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        handlers.get(SearchPluginProvider.ACTION_QUERY_ACCEPT)
                                .handle(
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("indexId", "demo.disabled"),
                                        auth));
    }

    @Test
    void acceptsQueryWithUnitIdWhenDataScopeAllows() {
        directory.allow("human-alice", "unit.store.a");
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(SearchPluginProvider.ACTION_INDEX_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("indexId", "demo.products")
                                .put("displayName", "Products"),
                        auth);

        var accepted =
                handlers.get(SearchPluginProvider.ACTION_QUERY_ACCEPT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("queryId", "q_scope_ok")
                                        .put("indexId", "demo.products")
                                        .set(
                                                "query",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("q", "shoes")
                                                        .put("unitId", "unit.store.a")
                                                        .put("humanRef", "human-alice")),
                                auth);
        assertTrue(accepted.path("accepted").asBoolean());
    }

    @Test
    void deniesQueryWithUnitIdWhenDataScopeRejects() {
        directory.allow("human-alice", "unit.store.a");
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(SearchPluginProvider.ACTION_INDEX_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("indexId", "demo.products")
                                .put("displayName", "Products"),
                        auth);

        assertThrows(
                IllegalArgumentException.class,
                () ->
                        handlers.get(SearchPluginProvider.ACTION_QUERY_ACCEPT)
                                .handle(
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("queryId", "q_scope_deny")
                                                .put("indexId", "demo.products")
                                                .set(
                                                        "query",
                                                        JsonNodeFactory.instance
                                                                .objectNode()
                                                                .put("q", "shoes")
                                                                .put("unitId", "unit.store.b")
                                                                .put("humanRef", "human-alice")),
                                        auth));
    }

    private static final class InMemoryIndexes implements SearchIndexAccess {
        private final ConcurrentHashMap<String, Index> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Document> documents = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Query> queries = new ConcurrentHashMap<>();

        private static String key(String owner, String id) {
            return owner + "\0" + id;
        }

        private static String docKey(String owner, String indexId, String documentId) {
            return owner + "\0" + indexId + "\0" + documentId;
        }

        private static String owner(String ownerAppCode) {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        }

        @Override
        public Index create(String indexId, String displayName, String ownerAppCode) {
            String o = owner(ownerAppCode);
            Index index =
                    new Index(
                            indexId,
                            displayName,
                            o,
                            "ACTIVE",
                            1L,
                            OffsetDateTime.now(ZoneOffset.UTC),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(key(o, indexId), index);
            return index;
        }

        @Override
        public Index update(
                String indexId, String displayName, long expectedRevision, String ownerAppCode) {
            String o = owner(ownerAppCode);
            Index current = rows.get(key(o, indexId));
            Index next =
                    new Index(
                            current.indexId(),
                            displayName,
                            o,
                            "ACTIVE",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(key(o, indexId), next);
            return next;
        }

        @Override
        public Index disable(String indexId, long expectedRevision, String ownerAppCode) {
            String o = owner(ownerAppCode);
            Index current = rows.get(key(o, indexId));
            Index next =
                    new Index(
                            current.indexId(),
                            current.displayName(),
                            o,
                            "DISABLED",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(key(o, indexId), next);
            return next;
        }

        @Override
        public List<Index> listActive() {
            return listActive(null);
        }

        @Override
        public List<Index> listActive(String ownerAppCode) {
            String filter =
                    ownerAppCode == null || ownerAppCode.isBlank()
                            ? (AppScope.isBound() ? AppScope.requireOwnerAppCode() : null)
                            : owner(ownerAppCode);
            return rows.values().stream()
                    .filter(index -> "ACTIVE".equals(index.status()))
                    .filter(index -> filter == null || filter.equals(index.ownerAppCode()))
                    .toList();
        }

        @Override
        public Optional<Index> find(String indexId, String ownerAppCode) {
            return Optional.ofNullable(rows.get(key(owner(ownerAppCode), indexId)));
        }

        @Override
        public Optional<Index> findActive(String indexId, String ownerAppCode) {
            return find(indexId, ownerAppCode).filter(index -> "ACTIVE".equals(index.status()));
        }

        @Override
        public Document upsertDocument(
                String indexId, String documentId, String ownerAppCode, String bodyJson) {
            String o = owner(ownerAppCode);
            String k = docKey(o, indexId, documentId);
            Document current = documents.get(k);
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            Document next =
                    current == null
                            ? new Document(indexId, documentId, o, bodyJson, 1L, now, now)
                            : new Document(
                                    indexId,
                                    documentId,
                                    o,
                                    bodyJson,
                                    current.revision() + 1,
                                    current.createdAt(),
                                    now);
            documents.put(k, next);
            return next;
        }

        @Override
        public boolean deleteDocument(String indexId, String documentId, String ownerAppCode) {
            return documents.remove(docKey(owner(ownerAppCode), indexId, documentId)) != null;
        }

        @Override
        public Optional<Document> findDocument(
                String indexId, String documentId, String ownerAppCode) {
            return Optional.ofNullable(
                    documents.get(docKey(owner(ownerAppCode), indexId, documentId)));
        }

        @Override
        public List<Document> listDocuments(String indexId, String ownerAppCode, int limit) {
            String o = owner(ownerAppCode);
            return documents.values().stream()
                    .filter(
                            document ->
                                    document.indexId().equals(indexId)
                                            && o.equals(document.ownerAppCode()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Query appendAccepted(
                String queryId, String indexId, String ownerAppCode, String queryJson) {
            String o = owner(ownerAppCode);
            Query query =
                    new Query(
                            queryId,
                            indexId,
                            o,
                            queryJson,
                            "ACCEPTED",
                            null,
                            null,
                            1L,
                            OffsetDateTime.now(ZoneOffset.UTC),
                            OffsetDateTime.now(ZoneOffset.UTC));
            queries.put(key(o, queryId), query);
            return query;
        }

        @Override
        public Optional<Query> findQuery(String queryId, String ownerAppCode) {
            return Optional.ofNullable(queries.get(key(owner(ownerAppCode), queryId)));
        }

        @Override
        public List<Query> listAccepted(int limit) {
            return queries.values().stream()
                    .filter(query -> "ACCEPTED".equals(query.status()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Query markCompleted(
                String queryId, String ownerAppCode, long expectedRevision, String resultJson) {
            String o = owner(ownerAppCode);
            Query current = queries.get(key(o, queryId));
            Query next =
                    new Query(
                            current.queryId(),
                            current.indexId(),
                            o,
                            current.queryJson(),
                            "COMPLETED",
                            resultJson,
                            null,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            queries.put(key(o, queryId), next);
            return next;
        }

        @Override
        public Query markFailed(
                String queryId, String ownerAppCode, long expectedRevision, String error) {
            String o = owner(ownerAppCode);
            Query current = queries.get(key(o, queryId));
            Query next =
                    new Query(
                            current.queryId(),
                            current.indexId(),
                            o,
                            current.queryJson(),
                            "FAILED",
                            null,
                            error,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            queries.put(key(o, queryId), next);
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

        @Override
        public Unit create(
                String unitId, String unitKind, String displayName, String parentUnitId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Unit update(String unitId, String displayName, long expectedRevision) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Unit disable(String unitId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Unit bindFrameworkNode(
                String unitId, String frameworkNodeId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Unit clearFrameworkNode(String unitId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Unit materializeParentRelation(String unitId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Unit> listActive(String parentUnitId, String unitKind) {
            return List.of();
        }

        @Override
        public Optional<Unit> findActive(String unitId) {
            return Optional.empty();
        }

        @Override
        public Optional<Unit> findAny(String unitId) {
            return Optional.empty();
        }

        @Override
        public Member bindMember(String memberId, String humanRef, String unitId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Member disableMember(String memberId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Member> findMember(String memberId) {
            return Optional.empty();
        }

        @Override
        public List<Member> listMembers(String humanRefOrNull, String unitIdOrNull) {
            return List.of();
        }

        @Override
        public DataScope setDataScope(
                String scopeId, String memberId, String scopeKind, String unitIdsJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<DataScope> findActiveDataScope(String memberId) {
            return Optional.empty();
        }

        @Override
        public List<String> listAllowedUnits(String humanRef) {
            return List.of();
        }
    }
}
