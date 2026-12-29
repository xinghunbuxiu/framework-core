package io.framework.workflow.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class WorkflowCompletionRunnerTest {

    @Test
    void claimsAndRunsEngineWhenOwnerActive() {
        WorkflowDefinitionService definitions = mock(WorkflowDefinitionService.class);
        WorkflowExecutionEngine engine = mock(WorkflowExecutionEngine.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.workflow")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        WorkflowDefinitionAccess.Instance accepted = instance("wf_1", "ACCEPTED", 1L, now);
        WorkflowDefinitionAccess.Instance running = instance("wf_1", "RUNNING", 2L, now);
        when(definitions.listAccepted(50)).thenReturn(List.of(accepted));
        when(definitions.claimRunning(eq("wf_1"), eq("demo.app"), eq(1L), any(), eq(60)))
                .thenReturn(Optional.of(running));
        when(engine.runUntilWaitOrEnd(running)).thenReturn(instance("wf_1", "COMPLETED", 3L, now));

        WorkflowCompletionRunner runner =
                new WorkflowCompletionRunner(definitions, engine, lifecycle, 200, 50);
        runner.drainOnce(now);

        verify(engine).runUntilWaitOrEnd(running);
        verify(definitions, never()).markFailed(anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        WorkflowDefinitionService definitions = mock(WorkflowDefinitionService.class);
        WorkflowExecutionEngine engine = mock(WorkflowExecutionEngine.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.workflow")).thenReturn(false);
        WorkflowCompletionRunner runner =
                new WorkflowCompletionRunner(definitions, engine, lifecycle, 200, 50);
        runner.drainOnce(OffsetDateTime.now(ZoneOffset.UTC));
        verify(definitions, never()).listAccepted(anyInt());
        verify(engine, never()).runUntilWaitOrEnd(any());
    }

    @Test
    void marksFailedWhenEngineThrows() {
        WorkflowDefinitionService definitions = mock(WorkflowDefinitionService.class);
        WorkflowExecutionEngine engine = mock(WorkflowExecutionEngine.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.workflow")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        WorkflowDefinitionAccess.Instance accepted = instance("wf_2", "ACCEPTED", 2L, now);
        WorkflowDefinitionAccess.Instance running = instance("wf_2", "RUNNING", 3L, now);
        when(definitions.listAccepted(50)).thenReturn(List.of(accepted));
        when(definitions.claimRunning(eq("wf_2"), eq("demo.app"), eq(2L), any(), eq(60)))
                .thenReturn(Optional.of(running));
        when(engine.runUntilWaitOrEnd(running)).thenThrow(new RuntimeException("boom"));
        when(definitions.findInstance("wf_2", "demo.app")).thenReturn(Optional.of(running));
        when(definitions.markFailed(eq("wf_2"), eq("demo.app"), eq(3L), anyString()))
                .thenReturn(running);

        WorkflowCompletionRunner runner =
                new WorkflowCompletionRunner(definitions, engine, lifecycle, 200, 50);
        runner.drainOnce(now);

        verify(definitions).markFailed(eq("wf_2"), eq("demo.app"), eq(3L), anyString());
    }

    private static WorkflowDefinitionAccess.Instance instance(
            String id, String status, long revision, OffsetDateTime now) {
        return new WorkflowDefinitionAccess.Instance(
                id,
                "demo.onboard",
                "demo.app",
                null,
                "{}",
                status,
                "start",
                "{}",
                WorkflowDefinitionAccess.DEFAULT_GRAPH_JSON,
                1,
                null,
                revision,
                now,
                now);
    }
}
