package io.framework.search;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.search.SearchIndexAccess;
import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    private final PluginContext context = new PluginContext() {
        @Override
        @SuppressWarnings("unchecked")
        public <T> T service(String serviceId, Class<T> serviceContract) {
            if (SearchPluginProvider.SERVICE_INDEX.equals(serviceId))
                return (T) indexes;
            throw new IllegalStateException("unexpected " + serviceId);
        }

        @Override public Map<String, String> configuration() { return Map.of(); }
    };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @Test
    void contributesIndexNode() {
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, Function.identity()));
        assertEquals(1, byKey.size());
        Map<String, ?> handlers = byKey.get(SearchPluginProvider.INDEX_CONTRIBUTION_KEY).handlers();
        assertTrue(handlers.containsKey(SearchPluginProvider.ACTION_INDEX_CREATE));
        assertTrue(handlers.containsKey(SearchPluginProvider.ACTION_INDEX_UPDATE));
        assertTrue(handlers.containsKey(SearchPluginProvider.ACTION_QUERY_ACCEPT));
        assertTrue(handlers.containsKey(SearchPluginProvider.ACTION_QUERY_GET));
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
        assertEquals(0, handlers.get(SearchPluginProvider.ACTION_INDEX_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth).path("items").size());
        assertFalse(handlers.get(SearchPluginProvider.ACTION_INDEX_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("indexId", "missing"), auth)
            .path("found").asBoolean());
    }

    @Test
    void acceptsAndGetsQueries() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(SearchPluginProvider.ACTION_INDEX_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("indexId", "demo.products")
                .put("displayName", "Products"), auth);

        var accepted = handlers.get(SearchPluginProvider.ACTION_QUERY_ACCEPT)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("queryId", "q_001")
                .put("indexId", "demo.products")
                .set("query", JsonNodeFactory.instance.objectNode().put("text", "shoes")), auth);
        assertTrue(accepted.path("accepted").asBoolean());
        assertEquals("q_001", accepted.path("queryId").asText());
        assertEquals("ACCEPTED", accepted.path("status").asText());

        var got = handlers.get(SearchPluginProvider.ACTION_QUERY_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("queryId", "q_001"), auth);
        assertTrue(got.path("found").asBoolean());
        assertTrue(got.path("queryJson").asText().contains("\"text\""));

        assertFalse(handlers.get(SearchPluginProvider.ACTION_QUERY_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("queryId", "missing"), auth)
            .path("found").asBoolean());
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

    private static final class InMemoryIndexes implements SearchIndexAccess {
        private final ConcurrentHashMap<String, Index> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Query> queries = new ConcurrentHashMap<>();

        @Override
        public Index create(String indexId, String displayName) {
            Index index = new Index(indexId, displayName, "ACTIVE", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
            rows.put(indexId, index);
            return index;
        }

        @Override
        public Index update(String indexId, String displayName, long expectedRevision) {
            Index current = rows.get(indexId);
            if (current == null || current.revision() != expectedRevision
                || !"ACTIVE".equals(current.status()))
                throw new IllegalStateException("Index revision conflict");
            Index next = new Index(current.indexId(), displayName,
                "ACTIVE", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(indexId, next);
            return next;
        }

        @Override
        public Index disable(String indexId, long expectedRevision) {
            Index current = rows.get(indexId);
            Index next = new Index(current.indexId(), current.displayName(),
                "DISABLED", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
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
        public Query appendAccepted(String queryId, String indexId, String queryJson) {
            Query query = new Query(queryId, indexId, queryJson, "ACCEPTED", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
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
        public Query markCompleted(String queryId, long expectedRevision) {
            return transition(queryId, expectedRevision, "COMPLETED");
        }

        @Override
        public Query markFailed(String queryId, long expectedRevision) {
            return transition(queryId, expectedRevision, "FAILED");
        }

        private Query transition(String queryId, long expectedRevision, String toStatus) {
            Query current = queries.get(queryId);
            if (current == null || current.revision() != expectedRevision
                || !"ACCEPTED".equals(current.status()))
                throw new IllegalStateException("Query revision conflict");
            Query next = new Query(current.queryId(), current.indexId(), current.queryJson(),
                toStatus, expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            queries.put(queryId, next);
            return next;
        }
    }
}
