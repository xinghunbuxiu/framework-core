package io.framework.core.workflow;

import io.framework.api.workflow.WorkflowDefinitionAccess;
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

class WorkflowCompletionRunnerTest {

    @Test
    void marksAcceptedInstancesCompletedWhenOwnerPluginActive() {
        WorkflowDefinitionService definitions = mock(WorkflowDefinitionService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.workflow")).thenReturn(true);
        WorkflowDefinitionAccess.Instance accepted = new WorkflowDefinitionAccess.Instance(
            "wf_1", "demo.onboard", null, "{}", "ACCEPTED", 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(definitions.listAccepted(50)).thenReturn(List.of(accepted));
        WorkflowCompletionRunner runner = new WorkflowCompletionRunner(definitions, lifecycle, 200, 50);
        runner.drainOnce();
        verify(definitions).markCompleted(eq("wf_1"), eq(1L));
        verify(definitions, never()).markFailed(anyString(), anyLong());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        WorkflowDefinitionService definitions = mock(WorkflowDefinitionService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.workflow")).thenReturn(false);
        WorkflowCompletionRunner runner = new WorkflowCompletionRunner(definitions, lifecycle, 200, 50);
        runner.drainOnce();
        verify(definitions, never()).listAccepted(50);
    }

    @Test
    void marksFailedWhenCompleteThrows() {
        WorkflowDefinitionService definitions = mock(WorkflowDefinitionService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.workflow")).thenReturn(true);
        WorkflowDefinitionAccess.Instance accepted = new WorkflowDefinitionAccess.Instance(
            "wf_2", "demo.onboard", null, "{}", "ACCEPTED", 2L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(definitions.listAccepted(50)).thenReturn(List.of(accepted));
        when(definitions.markCompleted("wf_2", 2L)).thenThrow(new RuntimeException("boom"));
        WorkflowCompletionRunner runner = new WorkflowCompletionRunner(definitions, lifecycle, 200, 50);
        runner.drainOnce();
        verify(definitions).markFailed(eq("wf_2"), eq(2L));
    }
}
