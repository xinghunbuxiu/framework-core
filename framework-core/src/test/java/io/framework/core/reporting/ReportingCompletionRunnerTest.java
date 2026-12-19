package io.framework.core.reporting;

import io.framework.api.reporting.ReportingReportAccess;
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

class ReportingCompletionRunnerTest {

    @Test
    void marksAcceptedExportsCompletedWhenOwnerPluginActive() {
        ReportingReportService reports = mock(ReportingReportService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.reporting")).thenReturn(true);
        ReportingReportAccess.Export accepted = new ReportingReportAccess.Export(
            "ex_1", "demo.sales", "{}", "ACCEPTED", 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(reports.listAccepted(50)).thenReturn(List.of(accepted));
        ReportingCompletionRunner runner = new ReportingCompletionRunner(reports, lifecycle, 200, 50);
        runner.drainOnce();
        verify(reports).markCompleted(eq("ex_1"), eq(1L));
        verify(reports, never()).markFailed(anyString(), anyLong());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        ReportingReportService reports = mock(ReportingReportService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.reporting")).thenReturn(false);
        ReportingCompletionRunner runner = new ReportingCompletionRunner(reports, lifecycle, 200, 50);
        runner.drainOnce();
        verify(reports, never()).listAccepted(50);
    }

    @Test
    void marksFailedWhenCompleteThrows() {
        ReportingReportService reports = mock(ReportingReportService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.reporting")).thenReturn(true);
        ReportingReportAccess.Export accepted = new ReportingReportAccess.Export(
            "ex_2", "demo.sales", "{}", "ACCEPTED", 2L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(reports.listAccepted(50)).thenReturn(List.of(accepted));
        when(reports.markCompleted("ex_2", 2L)).thenThrow(new RuntimeException("boom"));
        ReportingCompletionRunner runner = new ReportingCompletionRunner(reports, lifecycle, 200, 50);
        runner.drainOnce();
        verify(reports).markFailed(eq("ex_2"), eq(2L));
    }
}
