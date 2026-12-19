package io.framework.core.ai;

import io.framework.api.ai.AiModelAccess;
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

class AiCompletionRunnerTest {

    @Test
    void marksAcceptedInvocationsCompletedWhenOwnerPluginActive() {
        AiModelService models = mock(AiModelService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.ai")).thenReturn(true);
        AiModelAccess.Invocation accepted = new AiModelAccess.Invocation(
            "inv_1", "demo.gpt", "{}", "ACCEPTED", 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(models.listAccepted(50)).thenReturn(List.of(accepted));
        AiCompletionRunner runner = new AiCompletionRunner(models, lifecycle, 200, 50);
        runner.drainOnce();
        verify(models).markCompleted(eq("inv_1"), eq(1L));
        verify(models, never()).markFailed(anyString(), anyLong());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        AiModelService models = mock(AiModelService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.ai")).thenReturn(false);
        AiCompletionRunner runner = new AiCompletionRunner(models, lifecycle, 200, 50);
        runner.drainOnce();
        verify(models, never()).listAccepted(50);
    }

    @Test
    void marksFailedWhenCompleteThrows() {
        AiModelService models = mock(AiModelService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.ai")).thenReturn(true);
        AiModelAccess.Invocation accepted = new AiModelAccess.Invocation(
            "inv_2", "demo.gpt", "{}", "ACCEPTED", 2L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(models.listAccepted(50)).thenReturn(List.of(accepted));
        when(models.markCompleted("inv_2", 2L)).thenThrow(new RuntimeException("boom"));
        AiCompletionRunner runner = new AiCompletionRunner(models, lifecycle, 200, 50);
        runner.drainOnce();
        verify(models).markFailed(eq("inv_2"), eq(2L));
    }
}
