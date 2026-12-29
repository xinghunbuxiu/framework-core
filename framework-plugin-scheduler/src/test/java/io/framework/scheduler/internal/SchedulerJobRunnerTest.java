package io.framework.scheduler.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.event.EventOutboxAccess;
import io.framework.api.gate.ServiceActionInvoker;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.scheduler.SchedulerJobAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SchedulerJobRunnerTest {

    @Test
    void refusesEmptyOkWhenNoFireTarget() {
        SchedulerJobService jobs = mock(SchedulerJobService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        PluginRuntimeAccess services = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.scheduler")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime nextDue = now.minusMinutes(1);
        SchedulerJobAccess.Job job =
                job(
                        "demo.heartbeat",
                        null,
                        null,
                        null,
                        null,
                        "FIRE_ONCE",
                        nextDue,
                        1L,
                        now.minusHours(1));
        when(jobs.listActive()).thenReturn(List.of(job));
        when(jobs.claimDue(eq("demo.heartbeat"), eq("demo.app"), eq(1L), any(), eq(60)))
                .thenReturn(Optional.of(job));
        SchedulerJobRunner runner = newRunner(jobs, lifecycle, services, gateInvoker);
        runner.tickOnce(now);
        verify(jobs)
                .recordRun(
                        eq("demo.heartbeat"),
                        eq("demo.app"),
                        eq(1L),
                        any(),
                        eq(SchedulerCodes.RUN_FAILED),
                        any(),
                        anyInt());
        verify(jobs)
                .appendRun(
                        anyString(),
                        eq("demo.heartbeat"),
                        eq("demo.app"),
                        eq(SchedulerCodes.RUN_FAILED),
                        anyString(),
                        any(),
                        any(),
                        anyString());
        verify(services, never()).resolve(anyString(), anyString(), any());
        verify(gateInvoker, never()).invoke(anyString(), any(), any());
    }

    @Test
    void publishesOutboxWhenFireEventConfiguredAndEventPluginActive() {
        SchedulerJobService jobs = mock(SchedulerJobService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        PluginRuntimeAccess services = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        EventOutboxAccess outbox = mock(EventOutboxAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.scheduler")).thenReturn(true);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(true);
        when(services.resolve(
                        EventOutboxAccess.SERVICE_ID,
                        EventOutboxAccess.CONTRACT_VERSION,
                        EventOutboxAccess.class))
                .thenReturn(Optional.of(outbox));
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        SchedulerJobAccess.Job job =
                job(
                        "demo.fire",
                        "framework.ping",
                        "{\"n\":1}",
                        null,
                        null,
                        "FIRE_ONCE",
                        now.minusSeconds(5),
                        1L,
                        now.minusHours(1));
        when(jobs.listActive()).thenReturn(List.of(job));
        when(jobs.claimDue(eq("demo.fire"), eq("demo.app"), eq(1L), any(), eq(60)))
                .thenReturn(Optional.of(job));
        when(jobs.recordRun(
                        anyString(), anyString(), anyLong(), any(), anyString(), any(), anyInt()))
                .thenReturn(job);
        when(jobs.appendRun(
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        any(),
                        any(),
                        isNull()))
                .thenAnswer(
                        invocation ->
                                new SchedulerJobAccess.Run(
                                        invocation.getArgument(0),
                                        invocation.getArgument(1),
                                        invocation.getArgument(2),
                                        invocation.getArgument(3),
                                        invocation.getArgument(4),
                                        invocation.getArgument(5),
                                        invocation.getArgument(6),
                                        invocation.getArgument(7)));
        SchedulerJobRunner runner = newRunner(jobs, lifecycle, services, gateInvoker);
        runner.tickOnce(now);
        verify(outbox).append(anyString(), eq("framework.ping"), eq("{\"n\":1}"));
        verify(jobs)
                .recordRun(
                        eq("demo.fire"),
                        eq("demo.app"),
                        eq(1L),
                        any(),
                        eq(SchedulerCodes.RUN_OK),
                        any(),
                        anyInt());
        verify(jobs)
                .appendRun(
                        anyString(),
                        eq("demo.fire"),
                        eq("demo.app"),
                        eq(SchedulerCodes.RUN_OK),
                        eq(SchedulerCodes.FIRE_EVENT),
                        any(),
                        any(),
                        isNull());
        verify(gateInvoker, never()).invoke(anyString(), any(), any());
    }

    @Test
    void invokesGateWhenFireGateConfigured() {
        SchedulerJobService jobs = mock(SchedulerJobService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        PluginRuntimeAccess services = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.scheduler")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        SchedulerJobAccess.Job job =
                job(
                        "demo.gate",
                        null,
                        null,
                        "demo.action.run",
                        "{\"x\":1}",
                        "FIRE_ONCE",
                        now.minusSeconds(5),
                        1L,
                        now.minusHours(1));
        when(jobs.listActive()).thenReturn(List.of(job));
        when(jobs.claimDue(eq("demo.gate"), eq("demo.app"), eq(1L), any(), eq(60)))
                .thenReturn(Optional.of(job));
        when(jobs.recordRun(
                        anyString(), anyString(), anyLong(), any(), anyString(), any(), anyInt()))
                .thenReturn(job);
        when(jobs.appendRun(
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        any(),
                        any(),
                        isNull()))
                .thenAnswer(
                        invocation ->
                                new SchedulerJobAccess.Run(
                                        invocation.getArgument(0),
                                        invocation.getArgument(1),
                                        invocation.getArgument(2),
                                        invocation.getArgument(3),
                                        invocation.getArgument(4),
                                        invocation.getArgument(5),
                                        invocation.getArgument(6),
                                        invocation.getArgument(7)));
        SchedulerJobRunner runner = newRunner(jobs, lifecycle, services, gateInvoker);
        runner.tickOnce(now);
        verify(gateInvoker)
                .invoke(
                        eq("demo.action.run"),
                        eq(JsonNodeFactory.instance.objectNode().put("x", 1)),
                        any(UUID.class));
        verify(jobs)
                .appendRun(
                        anyString(),
                        eq("demo.gate"),
                        eq("demo.app"),
                        eq(SchedulerCodes.RUN_OK),
                        eq(SchedulerCodes.FIRE_GATE),
                        any(),
                        any(),
                        isNull());
        verify(services, never()).resolve(anyString(), anyString(), any());
    }

    @Test
    void marksFailedWhenFireEventConfiguredButEventPluginInactive() {
        SchedulerJobService jobs = mock(SchedulerJobService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        PluginRuntimeAccess services = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.scheduler")).thenReturn(true);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(false);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        SchedulerJobAccess.Job job =
                job(
                        "demo.fire",
                        "framework.ping",
                        "{}",
                        null,
                        null,
                        "FIRE_ONCE",
                        now.minusSeconds(5),
                        1L,
                        now.minusHours(1));
        when(jobs.listActive()).thenReturn(List.of(job));
        when(jobs.claimDue(eq("demo.fire"), eq("demo.app"), eq(1L), any(), eq(60)))
                .thenReturn(Optional.of(job));
        when(jobs.recordRun(
                        anyString(), anyString(), anyLong(), any(), anyString(), any(), anyInt()))
                .thenReturn(job);
        when(jobs.appendRun(
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        any(),
                        any(),
                        anyString()))
                .thenAnswer(
                        invocation ->
                                new SchedulerJobAccess.Run(
                                        invocation.getArgument(0),
                                        invocation.getArgument(1),
                                        invocation.getArgument(2),
                                        invocation.getArgument(3),
                                        invocation.getArgument(4),
                                        invocation.getArgument(5),
                                        invocation.getArgument(6),
                                        invocation.getArgument(7)));
        SchedulerJobRunner runner = newRunner(jobs, lifecycle, services, gateInvoker);
        runner.tickOnce(now);
        verify(jobs)
                .recordRun(
                        eq("demo.fire"),
                        eq("demo.app"),
                        eq(1L),
                        any(),
                        eq(SchedulerCodes.RUN_FAILED),
                        any(),
                        anyInt());
        verify(services, never()).resolve(anyString(), anyString(), any());
    }

    @Test
    void skipsFireAndReschedulesWhenMisfireSkipMissedFullInterval() {
        SchedulerJobService jobs = mock(SchedulerJobService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        PluginRuntimeAccess services = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.scheduler")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime scheduled = now.minusMinutes(3);
        SchedulerJobAccess.Job job =
                job(
                        "demo.skip",
                        "framework.ping",
                        "{}",
                        null,
                        null,
                        "SKIP",
                        scheduled,
                        1L,
                        now.minusHours(1));
        when(jobs.listActive()).thenReturn(List.of(job));
        when(jobs.claimDue(eq("demo.skip"), eq("demo.app"), eq(1L), any(), eq(60)))
                .thenReturn(Optional.of(job));
        when(jobs.reschedule(eq("demo.skip"), eq("demo.app"), eq(1L), any())).thenReturn(job);
        SchedulerJobRunner runner = newRunner(jobs, lifecycle, services, gateInvoker);
        runner.tickOnce(now);
        verify(jobs).reschedule(eq("demo.skip"), eq("demo.app"), eq(1L), any());
        verify(jobs, never())
                .recordRun(
                        anyString(), anyString(), anyLong(), any(), anyString(), any(), anyInt());
        verify(services, never()).resolve(anyString(), anyString(), any());
        verify(gateInvoker, never()).invoke(anyString(), any(), any());
    }

    @Test
    void skipsTickWhenOwnerPluginInactive() {
        SchedulerJobService jobs = mock(SchedulerJobService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        PluginRuntimeAccess services = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.scheduler")).thenReturn(false);
        SchedulerJobRunner runner = newRunner(jobs, lifecycle, services, gateInvoker);
        runner.tickOnce(OffsetDateTime.now(ZoneOffset.UTC));
        verify(jobs, never()).listActive();
        verify(jobs, never()).claimDue(anyString(), anyString(), anyLong(), any(), anyInt());
    }

    private static SchedulerJobRunner newRunner(
            SchedulerJobService jobs,
            PluginRuntimeAccess lifecycle,
            PluginRuntimeAccess services,
            ServiceActionInvoker gateInvoker) {
        return new SchedulerJobRunner(
                jobs, lifecycle, services, gateInvoker, new ObjectMapper(), 200, 30, 5);
    }

    private static SchedulerJobAccess.Job job(
            String jobId,
            String fireEventTypeId,
            String firePayloadJson,
            String fireGateActionId,
            String fireGatePayloadJson,
            String misfirePolicy,
            OffsetDateTime nextRunAt,
            long revision,
            OffsetDateTime createdAt) {
        return new SchedulerJobAccess.Job(
                jobId,
                "Demo",
                "0 */1 * * * *",
                "demo.app",
                "ACTIVE",
                fireEventTypeId,
                firePayloadJson,
                fireGateActionId,
                fireGatePayloadJson,
                "UTC",
                misfirePolicy,
                nextRunAt,
                null,
                null,
                null,
                0,
                revision,
                createdAt,
                createdAt);
    }
}
