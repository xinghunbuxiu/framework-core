package io.framework.integration.internal;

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
import org.junit.jupiter.api.Test;

class IntegrationWebhookCompletionRunnerTest {

    @Test
    void marksAcceptedWebhooksCompletedWhenOwnerPluginActive() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(true);
        IntegrationConnectionAccess.WebhookEvent accepted =
                new IntegrationConnectionAccess.WebhookEvent(
                        "evt_1",
                        "demo.http.rest",
                        "demo.app",
                        "{}",
                        "ACCEPTED",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        when(connections.listAcceptedWebhooks(50)).thenReturn(List.of(accepted));
        IntegrationWebhookCompletionRunner runner =
                new IntegrationWebhookCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        verify(connections).markWebhookCompleted(eq("evt_1"), eq("demo.app"), eq(1L));
        verify(connections, never()).markWebhookFailed(anyString(), anyString(), anyLong());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(false);
        IntegrationWebhookCompletionRunner runner =
                new IntegrationWebhookCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        verify(connections, never()).listAcceptedWebhooks(50);
    }

    @Test
    void marksFailedWhenCompleteThrows() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.integration")).thenReturn(true);
        IntegrationConnectionAccess.WebhookEvent accepted =
                new IntegrationConnectionAccess.WebhookEvent(
                        "evt_2",
                        "demo.http.rest",
                        "demo.app",
                        "{}",
                        "ACCEPTED",
                        2L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        when(connections.listAcceptedWebhooks(50)).thenReturn(List.of(accepted));
        when(connections.markWebhookCompleted("evt_2", "demo.app", 2L))
                .thenThrow(new RuntimeException("boom"));
        IntegrationWebhookCompletionRunner runner =
                new IntegrationWebhookCompletionRunner(connections, lifecycle, 200, 50);
        runner.drainOnce();
        verify(connections).markWebhookFailed(eq("evt_2"), eq("demo.app"), eq(2L));
    }
}
