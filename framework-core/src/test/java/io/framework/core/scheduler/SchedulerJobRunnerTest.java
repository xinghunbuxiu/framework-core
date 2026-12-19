package io.framework.core.scheduler;

import io.framework.api.event.EventOutboxAccess;
import io.framework.api.scheduler.SchedulerJobAccess;
import io.framework.core.event.EventOutboxAccessConfiguration;
import io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle;
import io.framework.core.plugin.PluginServiceRegistry;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SchedulerJobRunnerTest {

    @Test
    void recordsRunWhenCronIsDueAndOwnerActive() {
        SchedulerJobService jobs = mock(SchedulerJobService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        PluginServiceRegistry services = mock(PluginServiceRegistry.class);
        when(lifecycle.isRegisteredForOwner("io.framework.scheduler")).thenReturn(true);
        OffsetDateTime created = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(10);
        SchedulerJobAccess.Job job = new SchedulerJobAccess.Job(
            "demo.heartbeat", "Heartbeat", "0 */1 * * * *", "ACTIVE",
            null, null, null, null, 1L, created, created);
        when(jobs.listActive()).thenReturn(List.of(job));
        SchedulerJobRunner runner = new SchedulerJobRunner(jobs, lifecycle, services, 200);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        runner.tickOnce(now);
        verify(jobs).recordRun(eq("demo.heartbeat"), eq(1L), any(OffsetDateTime.class), eq(SchedulerCodes.RUN_OK));
        verify(services, never()).resolve(anyString(), anyString(), any());
    }

    @Test
    void publishesOutboxWhenFireEventConfiguredAndEventPluginActive() {
        SchedulerJobService jobs = mock(SchedulerJobService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        PluginServiceRegistry services = mock(PluginServiceRegistry.class);
        EventOutboxAccess outbox = mock(EventOutboxAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.scheduler")).thenReturn(true);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(true);
        when(services.resolve(
            EventOutboxAccessConfiguration.SERVICE_ID,
            EventOutboxAccessConfiguration.CONTRACT_VERSION,
            EventOutboxAccess.class)).thenReturn(Optional.of(outbox));
        OffsetDateTime created = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(10);
        SchedulerJobAccess.Job job = new SchedulerJobAccess.Job(
            "demo.fire", "Fire", "0 */1 * * * *", "ACTIVE",
            "framework.ping", "{\"n\":1}", null, null, 1L, created, created);
        when(jobs.listActive()).thenReturn(List.of(job));
        SchedulerJobRunner runner = new SchedulerJobRunner(jobs, lifecycle, services, 200);
        runner.tickOnce(OffsetDateTime.now(ZoneOffset.UTC));
        verify(outbox).append(anyString(), eq("framework.ping"), eq("{\"n\":1}"));
        verify(jobs).recordRun(eq("demo.fire"), eq(1L), any(OffsetDateTime.class), eq(SchedulerCodes.RUN_OK));
    }

    @Test
    void marksFailedWhenFireEventConfiguredButEventPluginInactive() {
        SchedulerJobService jobs = mock(SchedulerJobService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        PluginServiceRegistry services = mock(PluginServiceRegistry.class);
        when(lifecycle.isRegisteredForOwner("io.framework.scheduler")).thenReturn(true);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(false);
        OffsetDateTime created = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(10);
        SchedulerJobAccess.Job job = new SchedulerJobAccess.Job(
            "demo.fire", "Fire", "0 */1 * * * *", "ACTIVE",
            "framework.ping", "{}", null, null, 1L, created, created);
        when(jobs.listActive()).thenReturn(List.of(job));
        SchedulerJobRunner runner = new SchedulerJobRunner(jobs, lifecycle, services, 200);
        runner.tickOnce(OffsetDateTime.now(ZoneOffset.UTC));
        verify(jobs).recordRun(eq("demo.fire"), eq(1L), any(OffsetDateTime.class), eq(SchedulerCodes.RUN_FAILED));
        verify(services, never()).resolve(anyString(), anyString(), any());
    }

    @Test
    void skipsTickWhenOwnerPluginInactive() {
        SchedulerJobService jobs = mock(SchedulerJobService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        PluginServiceRegistry services = mock(PluginServiceRegistry.class);
        when(lifecycle.isRegisteredForOwner("io.framework.scheduler")).thenReturn(false);
        SchedulerJobRunner runner = new SchedulerJobRunner(jobs, lifecycle, services, 200);
        runner.tickOnce(OffsetDateTime.now(ZoneOffset.UTC));
        verify(jobs, never()).listActive();
    }
}
