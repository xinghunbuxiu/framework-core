package io.framework.core.integration;

import io.framework.api.integration.IntegrationConnectionAccess;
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

class IntegrationSyncCompletionRunnerTest {

    @Test
    void marksAcceptedInboundSyncJobsCompletedWhenOwnerPluginActive() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(true);
        IntegrationConnectionAccess.SyncJob inbound = new IntegrationConnectionAccess.SyncJob(
            "sync_1", "demo.http.rest", "INBOUND", "order", "{}", "ACCEPTED", null, null, 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(connections.listAcceptedSyncJobs(50)).thenReturn(List.of(inbound));
        IntegrationSyncCompletionRunner runner =
            new IntegrationSyncCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        verify(connections).markSyncCompleted(eq("sync_1"), eq(1L));
        verify(connections, never()).markSyncFailed(anyString(), anyLong());
    }

    @Test
    void skipsOutboundAcceptedJobs() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(true);
        IntegrationConnectionAccess.SyncJob outbound = new IntegrationConnectionAccess.SyncJob(
            "sync_out", "demo.http.rest", "OUTBOUND", "order", "{}", "ACCEPTED", null, null, 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(connections.listAcceptedSyncJobs(50)).thenReturn(List.of(outbound));
        IntegrationSyncCompletionRunner runner =
            new IntegrationSyncCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        verify(connections, never()).markSyncCompleted(anyString(), anyLong());
        verify(connections, never()).markSyncFailed(anyString(), anyLong());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(false);
        IntegrationSyncCompletionRunner runner =
            new IntegrationSyncCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        verify(connections, never()).listAcceptedSyncJobs(50);
    }

    @Test
    void marksFailedWhenCompleteThrows() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(true);
        IntegrationConnectionAccess.SyncJob accepted = new IntegrationConnectionAccess.SyncJob(
            "sync_2", "demo.http.rest", "INBOUND", "sku", "{}", "ACCEPTED", null, null, 2L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(connections.listAcceptedSyncJobs(50)).thenReturn(List.of(accepted));
        when(connections.markSyncCompleted("sync_2", 2L)).thenThrow(new RuntimeException("boom"));
        IntegrationSyncCompletionRunner runner =
            new IntegrationSyncCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        verify(connections).markSyncFailed(eq("sync_2"), eq(2L));
    }
}
