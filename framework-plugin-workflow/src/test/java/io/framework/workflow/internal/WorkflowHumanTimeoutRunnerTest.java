package io.framework.workflow.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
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
import org.junit.jupiter.api.Test;

class WorkflowHumanTimeoutRunnerTest {

    @Test
    void rejectsExpiredOpenTasks() {
        WorkflowDefinitionService definitions = mock(WorkflowDefinitionService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.workflow")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        WorkflowDefinitionAccess.Task stale =
                new WorkflowDefinitionAccess.Task(
                        "task_old",
                        "wf_1",
                        "demo.app",
                        "approve",
                        WorkflowCodes.TASK_OPEN,
                        "user:a",
                        null,
                        now.minusHours(2),
                        null);
        when(definitions.listOpenTasksCreatedBefore(any(), eq(50))).thenReturn(List.of(stale));
        when(definitions.rejectTaskAndFail(eq("task_old"), eq("demo.app"), anyString()))
                .thenReturn(
                        new WorkflowDefinitionAccess.Instance(
                                "wf_1",
                                "def",
                                "demo.app",
                                null,
                                "{}",
                                WorkflowCodes.INSTANCE_FAILED,
                                "approve",
                                "{}",
                                null,
                                1,
                                null,
                                3L,
                                now,
                                now));

        WorkflowHumanTimeoutRunner runner =
                new WorkflowHumanTimeoutRunner(definitions, lifecycle, 500, 60);
        runner.tickOnce(now);

        verify(definitions).rejectTaskAndFail(eq("task_old"), eq("demo.app"), anyString());
    }

    @Test
    void skipsWhenPluginInactive() {
        WorkflowDefinitionService definitions = mock(WorkflowDefinitionService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.workflow")).thenReturn(false);
        WorkflowHumanTimeoutRunner runner =
                new WorkflowHumanTimeoutRunner(definitions, lifecycle, 500, 60);
        runner.tickOnce(OffsetDateTime.now(ZoneOffset.UTC));
        verify(definitions, never()).listOpenTasksCreatedBefore(any(), anyInt());
    }
}
