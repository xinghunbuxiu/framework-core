package io.framework.ai.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.framework.api.ai.AiModelAccess;
import io.framework.api.plugin.PluginRuntimeAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class AiCompletionRunnerTest {

    @Test
    void completesWithProviderOutputWhenOwnerPluginActive() {
        AiModelService models = mock(AiModelService.class);
        LocalAiProvider provider = mock(LocalAiProvider.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.ai")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        AiModelAccess.Invocation accepted =
                new AiModelAccess.Invocation(
                        "inv_1",
                        "demo.gpt",
                        "demo.app",
                        "{\"prompt\":\"hi\"}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        now,
                        now);
        when(models.listAccepted(50)).thenReturn(List.of(accepted));
        when(provider.complete(accepted)).thenReturn("{\"backend\":\"local\",\"echo\":\"hi\"}");
        when(models.markCompleted(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(accepted);

        AiCompletionRunner runner = new AiCompletionRunner(models, provider, lifecycle, 200, 50);
        runner.drainOnce();

        verify(provider).complete(accepted);
        verify(models).markCompleted(eq("inv_1"), eq("demo.app"), eq(1L), anyString());
        verify(models, never()).markFailed(anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        AiModelService models = mock(AiModelService.class);
        LocalAiProvider provider = mock(LocalAiProvider.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.ai")).thenReturn(false);
        AiCompletionRunner runner = new AiCompletionRunner(models, provider, lifecycle, 200, 50);
        runner.drainOnce();
        verify(models, never()).listAccepted(50);
        verify(provider, never()).complete(any());
    }

    @Test
    void marksFailedWhenProviderThrows() {
        AiModelService models = mock(AiModelService.class);
        LocalAiProvider provider = mock(LocalAiProvider.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.ai")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        AiModelAccess.Invocation accepted =
                new AiModelAccess.Invocation(
                        "inv_2",
                        "demo.gpt",
                        "demo.app",
                        "{}",
                        "ACCEPTED",
                        null,
                        null,
                        2L,
                        now,
                        now);
        when(models.listAccepted(50)).thenReturn(List.of(accepted));
        when(provider.complete(accepted)).thenThrow(new RuntimeException("BLOCKED"));
        when(models.markFailed(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(accepted);

        AiCompletionRunner runner = new AiCompletionRunner(models, provider, lifecycle, 200, 50);
        runner.drainOnce();

        verify(models).markFailed(eq("inv_2"), eq("demo.app"), eq(2L), anyString());
        verify(models, never()).markCompleted(anyString(), anyString(), anyLong(), anyString());
    }
}
