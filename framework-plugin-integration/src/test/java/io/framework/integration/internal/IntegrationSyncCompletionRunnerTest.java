package io.framework.integration.internal;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.plugin.PluginRuntimeAccess;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class IntegrationSyncCompletionRunnerTest {

    @Test
    void finishesInboundWithMappedEvidenceWhenMappingPresent() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(true);
        IntegrationConnectionAccess.SyncJob inbound =
                new IntegrationConnectionAccess.SyncJob(
                        "sync_1",
                        "demo.http.rest",
                        "demo.app",
                        "INBOUND",
                        "order",
                        "{\"data\":{\"tradeNo\":\"T1\"}}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        when(connections.listAcceptedSyncJobs(50)).thenReturn(List.of(inbound));
        when(connections.findSyncMapping("demo.http.rest", "demo.app", "order"))
                .thenReturn(
                        Optional.of(
                                new IntegrationConnectionAccess.SyncMapping(
                                        "demo.http.rest",
                                        "order",
                                        "{\"request\":[],\"response\":[{\"op\":\"copy\",\"from\":\"data.tradeNo\",\"to\":\"channelTradeId\"}]}",
                                        1L,
                                        OffsetDateTime.now(),
                                        OffsetDateTime.now())));
        IntegrationSyncCompletionRunner runner =
                new IntegrationSyncCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        ArgumentCaptor<String> responseCaptor = ArgumentCaptor.forClass(String.class);
        verify(connections)
                .finishInboundSyncMapped(
                        eq("sync_1"), eq("demo.app"), eq(1L), responseCaptor.capture());
        assertTrue(responseCaptor.getValue().contains("channelTradeId"));
        assertTrue(responseCaptor.getValue().contains("T1"));
        verify(connections, never()).markSyncCompleted(anyString(), anyString(), anyLong());
        verify(connections, never()).markSyncFailed(anyString(), anyString(), anyLong());
    }

    @Test
    void marksFailedWhenMappingMissing() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(true);
        IntegrationConnectionAccess.SyncJob inbound =
                new IntegrationConnectionAccess.SyncJob(
                        "sync_1",
                        "demo.http.rest",
                        "demo.app",
                        "INBOUND",
                        "order",
                        "{}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        when(connections.listAcceptedSyncJobs(50)).thenReturn(List.of(inbound));
        when(connections.findSyncMapping("demo.http.rest", "demo.app", "order"))
                .thenReturn(Optional.empty());
        IntegrationSyncCompletionRunner runner =
                new IntegrationSyncCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        verify(connections).markSyncFailed(eq("sync_1"), eq("demo.app"), eq(1L));
        verify(connections, never())
                .finishInboundSyncMapped(anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    void skipsOutboundAcceptedJobs() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(true);
        IntegrationConnectionAccess.SyncJob outbound =
                new IntegrationConnectionAccess.SyncJob(
                        "sync_out",
                        "demo.http.rest",
                        "demo.app",
                        "OUTBOUND",
                        "order",
                        "{}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        when(connections.listAcceptedSyncJobs(50)).thenReturn(List.of(outbound));
        IntegrationSyncCompletionRunner runner =
                new IntegrationSyncCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        verify(connections, never())
                .finishInboundSyncMapped(anyString(), anyString(), anyLong(), anyString());
        verify(connections, never()).markSyncCompleted(anyString(), anyString(), anyLong());
        verify(connections, never()).markSyncFailed(anyString(), anyString(), anyLong());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(false);
        IntegrationSyncCompletionRunner runner =
                new IntegrationSyncCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        verify(connections, never()).listAcceptedSyncJobs(50);
    }

    @Test
    void marksFailedWhenCompleteThrows() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(true);
        IntegrationConnectionAccess.SyncJob accepted =
                new IntegrationConnectionAccess.SyncJob(
                        "sync_2",
                        "demo.http.rest",
                        "demo.app",
                        "INBOUND",
                        "sku",
                        "{}",
                        "ACCEPTED",
                        null,
                        null,
                        2L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        when(connections.listAcceptedSyncJobs(50)).thenReturn(List.of(accepted));
        when(connections.findSyncMapping("demo.http.rest", "demo.app", "sku"))
                .thenReturn(
                        Optional.of(
                                new IntegrationConnectionAccess.SyncMapping(
                                        "demo.http.rest",
                                        "sku",
                                        "{\"request\":[],\"response\":[]}",
                                        1L,
                                        OffsetDateTime.now(),
                                        OffsetDateTime.now())));
        when(connections.finishInboundSyncMapped(eq("sync_2"), eq("demo.app"), eq(2L), anyString()))
                .thenThrow(new RuntimeException("boom"));
        IntegrationSyncCompletionRunner runner =
                new IntegrationSyncCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        verify(connections).markSyncFailed(eq("sync_2"), eq("demo.app"), eq(2L));
    }
}
