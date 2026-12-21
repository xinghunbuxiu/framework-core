package io.framework.core.search;

import io.framework.api.search.SearchIndexAccess;
import io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SearchCompletionRunnerTest {

    @Test
    void marksAcceptedQueriesCompletedWhenOwnerPluginActive() {
        SearchIndexService indexes = mock(SearchIndexService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.search")).thenReturn(true);
        SearchIndexAccess.Query accepted = new SearchIndexAccess.Query(
            "q_1", "demo.products", "{}", "ACCEPTED", 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(indexes.listAccepted(50)).thenReturn(List.of(accepted));
        SearchCompletionRunner runner = new SearchCompletionRunner(indexes, lifecycle, 200, 50);
        runner.drainOnce();
        verify(indexes).markCompleted(eq("q_1"), eq(1L));
        verify(indexes, never()).markFailed(anyString(), anyLong());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        SearchIndexService indexes = mock(SearchIndexService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.search")).thenReturn(false);
        SearchCompletionRunner runner = new SearchCompletionRunner(indexes, lifecycle, 200, 50);
        runner.drainOnce();
        verify(indexes, never()).listAccepted(50);
    }

    @Test
    void marksFailedWhenCompleteThrows() {
        SearchIndexService indexes = mock(SearchIndexService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.search")).thenReturn(true);
        SearchIndexAccess.Query accepted = new SearchIndexAccess.Query(
            "q_2", "demo.products", "{}", "ACCEPTED", 2L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(indexes.listAccepted(50)).thenReturn(List.of(accepted));
        when(indexes.markCompleted("q_2", 2L)).thenThrow(new RuntimeException("boom"));
        SearchCompletionRunner runner = new SearchCompletionRunner(indexes, lifecycle, 200, 50);
        runner.drainOnce();
        verify(indexes).markFailed(eq("q_2"), eq(2L));
    }
}
