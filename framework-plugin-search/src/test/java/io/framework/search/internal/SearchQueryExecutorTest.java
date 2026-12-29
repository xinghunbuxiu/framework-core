package io.framework.search.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.search.SearchIndexAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SearchQueryExecutorTest {

    @Test
    void returnsMatchingDocumentHits() throws Exception {
        SearchIndexService indexes = mock(SearchIndexService.class);
        ObjectMapper mapper = new ObjectMapper();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(indexes.findActive("demo.products", "demo.app"))
                .thenReturn(
                        Optional.of(
                                new SearchIndexAccess.Index(
                                        "demo.products",
                                        "Products",
                                        "demo.app",
                                        "ACTIVE",
                                        1L,
                                        now,
                                        now)));
        when(indexes.listDocuments("demo.products", "demo.app", 500))
                .thenReturn(
                        List.of(
                                new SearchIndexAccess.Document(
                                        "demo.products",
                                        "doc_1",
                                        "demo.app",
                                        "{\"title\":\"Green Apple\"}",
                                        1L,
                                        now,
                                        now),
                                new SearchIndexAccess.Document(
                                        "demo.products",
                                        "doc_2",
                                        "demo.app",
                                        "{\"title\":\"Banana\"}",
                                        1L,
                                        now,
                                        now)));

        SearchQueryExecutor executor = new SearchQueryExecutor(indexes, mapper);
        SearchIndexAccess.Query query =
                new SearchIndexAccess.Query(
                        "q_1",
                        "demo.products",
                        "demo.app",
                        "{\"q\":\"apple\"}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        now,
                        now);

        JsonNode result = mapper.readTree(executor.execute(query));
        assertEquals("local", result.path("backend").asText());
        assertEquals(1, result.path("total").asInt());
        assertEquals("doc_1", result.path("hits").get(0).path("documentId").asText());
        assertTrue(result.path("hits").toString().contains("doc_1"));
    }

    @Test
    void filtersHitsByQueryUnitId() throws Exception {
        SearchIndexService indexes = mock(SearchIndexService.class);
        ObjectMapper mapper = new ObjectMapper();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(indexes.findActive("demo.products", "demo.app"))
                .thenReturn(
                        Optional.of(
                                new SearchIndexAccess.Index(
                                        "demo.products",
                                        "Products",
                                        "demo.app",
                                        "ACTIVE",
                                        1L,
                                        now,
                                        now)));
        when(indexes.listDocuments("demo.products", "demo.app", 500))
                .thenReturn(
                        List.of(
                                new SearchIndexAccess.Document(
                                        "demo.products",
                                        "doc_a",
                                        "demo.app",
                                        "{\"title\":\"Apple\",\"unitId\":\"store.a\"}",
                                        1L,
                                        now,
                                        now),
                                new SearchIndexAccess.Document(
                                        "demo.products",
                                        "doc_b",
                                        "demo.app",
                                        "{\"title\":\"Apple\",\"unitId\":\"store.b\"}",
                                        1L,
                                        now,
                                        now),
                                new SearchIndexAccess.Document(
                                        "demo.products",
                                        "doc_none",
                                        "demo.app",
                                        "{\"title\":\"Apple\"}",
                                        1L,
                                        now,
                                        now)));

        SearchQueryExecutor executor = new SearchQueryExecutor(indexes, mapper);
        SearchIndexAccess.Query query =
                new SearchIndexAccess.Query(
                        "q_2",
                        "demo.products",
                        "demo.app",
                        "{\"q\":\"Apple\",\"unitId\":\"store.a\"}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        now,
                        now);

        JsonNode result = mapper.readTree(executor.execute(query));
        assertEquals(1, result.path("total").asInt());
        assertEquals("store.a", result.path("unitId").asText());
        assertEquals("doc_a", result.path("hits").get(0).path("documentId").asText());
    }
}
