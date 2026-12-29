package io.framework.search.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.search.SearchIndexAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class SearchCompletionRunnerTest {

    @Test
    void executesQueryAndStoresResultHits() {
        SearchIndexService indexes = mock(SearchIndexService.class);
        SearchQueryExecutor executor = mock(SearchQueryExecutor.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.search")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        SearchIndexAccess.Query accepted =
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
        when(indexes.listAccepted(50)).thenReturn(List.of(accepted));
        when(executor.execute(accepted))
                .thenReturn(
                        "{\"backend\":\"local\",\"q\":\"apple\",\"total\":1,\"hits\":[{\"documentId\":\"doc_1\"}]}");
        when(indexes.markCompleted(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(accepted);

        SearchCompletionRunner runner =
                new SearchCompletionRunner(indexes, executor, lifecycle, 200, 50);
        runner.drainOnce();

        verify(executor).execute(accepted);
        verify(indexes).markCompleted(eq("q_1"), eq("demo.app"), eq(1L), anyString());
        verify(indexes, never()).markFailed(anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        SearchIndexService indexes = mock(SearchIndexService.class);
        SearchQueryExecutor executor = mock(SearchQueryExecutor.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.search")).thenReturn(false);
        SearchCompletionRunner runner =
                new SearchCompletionRunner(indexes, executor, lifecycle, 200, 50);
        runner.drainOnce();
        verify(indexes, never()).listAccepted(50);
        verify(executor, never()).execute(any());
    }

    @Test
    void marksFailedWhenExecuteThrows() {
        SearchIndexService indexes = mock(SearchIndexService.class);
        SearchQueryExecutor executor = mock(SearchQueryExecutor.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.search")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        SearchIndexAccess.Query accepted =
                new SearchIndexAccess.Query(
                        "q_2",
                        "demo.products",
                        "demo.app",
                        "{}",
                        "ACCEPTED",
                        null,
                        null,
                        2L,
                        now,
                        now);
        when(indexes.listAccepted(50)).thenReturn(List.of(accepted));
        when(executor.execute(accepted)).thenThrow(new RuntimeException("boom"));
        when(indexes.markFailed(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(accepted);

        SearchCompletionRunner runner =
                new SearchCompletionRunner(indexes, executor, lifecycle, 200, 50);
        runner.drainOnce();

        verify(indexes).markFailed(eq("q_2"), eq("demo.app"), eq(2L), anyString());
        verify(indexes, never()).markCompleted(anyString(), anyString(), anyLong(), anyString());
    }
}
