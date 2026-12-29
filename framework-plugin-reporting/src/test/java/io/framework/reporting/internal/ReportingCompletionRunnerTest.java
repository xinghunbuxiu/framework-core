package io.framework.reporting.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.reporting.ReportingReportAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReportingCompletionRunnerTest {

    @Test
    void exportsArtifactAndMarksCompleted() {
        ReportingReportService reports = mock(ReportingReportService.class);
        LocalReportingExporter exporter = mock(LocalReportingExporter.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.reporting")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        ReportingReportAccess.Export accepted =
                new ReportingReportAccess.Export(
                        "ex_1",
                        "demo.sales",
                        "app.reports",
                        "{}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        now,
                        now);
        when(reports.listAccepted(50)).thenReturn(List.of(accepted));
        when(exporter.export(accepted)).thenReturn("{\"backend\":\"local\",\"format\":\"csv\"}");
        when(reports.markCompleted(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(accepted);

        ReportingCompletionRunner runner =
                new ReportingCompletionRunner(reports, exporter, lifecycle, 200, 50);
        runner.drainOnce();

        verify(exporter).export(accepted);
        verify(reports).markCompleted(eq("ex_1"), eq("app.reports"), eq(1L), anyString());
        verify(reports, never()).markFailed(anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        ReportingReportService reports = mock(ReportingReportService.class);
        LocalReportingExporter exporter = mock(LocalReportingExporter.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.reporting")).thenReturn(false);
        ReportingCompletionRunner runner =
                new ReportingCompletionRunner(reports, exporter, lifecycle, 200, 50);
        runner.drainOnce();
        verify(reports, never()).listAccepted(50);
        verify(exporter, never()).export(any());
    }

    @Test
    void marksFailedWhenExportThrows() {
        ReportingReportService reports = mock(ReportingReportService.class);
        LocalReportingExporter exporter = mock(LocalReportingExporter.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.reporting")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        ReportingReportAccess.Export accepted =
                new ReportingReportAccess.Export(
                        "ex_2",
                        "demo.sales",
                        "app.reports",
                        "{}",
                        "ACCEPTED",
                        null,
                        null,
                        2L,
                        now,
                        now);
        when(reports.listAccepted(50)).thenReturn(List.of(accepted));
        when(exporter.export(accepted)).thenThrow(new RuntimeException("boom"));
        when(reports.markFailed(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(accepted);

        ReportingCompletionRunner runner =
                new ReportingCompletionRunner(reports, exporter, lifecycle, 200, 50);
        runner.drainOnce();

        verify(reports).markFailed(eq("ex_2"), eq("app.reports"), eq(2L), anyString());
        verify(reports, never()).markCompleted(anyString(), anyString(), anyLong(), anyString());
    }
}
