package io.framework.reporting.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.reporting.ReportingReportAccess;
import io.framework.api.storage.StorageObjectAccess;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class LocalReportingExporterTest {

    @Test
    void generatesCsvArtifact() throws Exception {
        ReportingReportService reports = mock(ReportingReportService.class);
        ObjectMapper mapper = new ObjectMapper();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(reports.findActive("demo.sales", "app.reports"))
                .thenReturn(
                        Optional.of(
                                new ReportingReportAccess.Report(
                                        "demo.sales",
                                        "Sales",
                                        "app.reports",
                                        "ACTIVE",
                                        1L,
                                        now,
                                        now)));
        LocalReportingExporter exporter =
                new LocalReportingExporter(
                        reports,
                        mock(PluginRuntimeAccess.class),
                        mock(PluginRuntimeAccess.class),
                        mapper);
        ReportingReportAccess.Export export =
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

        JsonNode artifact = mapper.readTree(exporter.export(export));
        assertEquals("local", artifact.path("backend").asText());
        assertEquals("csv", artifact.path("format").asText());
        String decoded =
                new String(
                        Base64.getDecoder().decode(artifact.path("contentBase64").asText()),
                        StandardCharsets.UTF_8);
        assertTrue(decoded.contains("demo.sales"));
        assertTrue(decoded.contains("Sales"));
    }

    @Test
    void persistStoragePutsObjectWhenOptIn() throws Exception {
        ReportingReportService reports = mock(ReportingReportService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        PluginRuntimeAccess services = mock(PluginRuntimeAccess.class);
        StorageObjectAccess storage = mock(StorageObjectAccess.class);
        ObjectMapper mapper = new ObjectMapper();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(reports.findActive("demo.sales", "app.reports"))
                .thenReturn(
                        Optional.of(
                                new ReportingReportAccess.Report(
                                        "demo.sales",
                                        "Sales",
                                        "app.reports",
                                        "ACTIVE",
                                        1L,
                                        now,
                                        now)));
        when(lifecycle.isRegisteredForOwner("io.framework.storage")).thenReturn(true);
        when(services.resolve(
                        eq(StorageObjectAccess.SERVICE_ID),
                        eq(StorageObjectAccess.CONTRACT_VERSION),
                        eq(StorageObjectAccess.class)))
                .thenReturn(Optional.of(storage));
        when(storage.put(
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        isNull(),
                        isNull(),
                        any(byte[].class)))
                .thenReturn(
                        new StorageObjectAccess.ObjectMeta(
                                "rpt.ex_2",
                                "local.default",
                                "report-export-ex_2",
                                "text/csv",
                                12L,
                                "sha",
                                "app.reports",
                                "ACTIVE",
                                1L,
                                now,
                                now));

        LocalReportingExporter exporter =
                new LocalReportingExporter(reports, lifecycle, services, mapper);
        ReportingReportAccess.Export export =
                new ReportingReportAccess.Export(
                        "ex_2",
                        "demo.sales",
                        "app.reports",
                        "{\"persistStorage\":true,\"ownerAppCode\":\"app.reports\"}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        now,
                        now);

        JsonNode artifact = mapper.readTree(exporter.export(export));
        assertEquals("rpt.ex_2", artifact.path("storageObjectId").asText());
        verify(storage)
                .put(
                        eq("rpt.ex_2"),
                        eq("report-export-ex_2"),
                        eq("text/csv"),
                        eq("app.reports"),
                        isNull(),
                        isNull(),
                        any(byte[].class));
    }

    @Test
    void persistStorageRejectsMissingOwnerAppCode() throws Exception {
        ReportingReportService reports = mock(ReportingReportService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        PluginRuntimeAccess services = mock(PluginRuntimeAccess.class);
        ObjectMapper mapper = new ObjectMapper();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(reports.findActive("demo.sales", "app.reports"))
                .thenReturn(
                        Optional.of(
                                new ReportingReportAccess.Report(
                                        "demo.sales",
                                        "Sales",
                                        "app.reports",
                                        "ACTIVE",
                                        1L,
                                        now,
                                        now)));
        when(lifecycle.isRegisteredForOwner("io.framework.storage")).thenReturn(true);

        LocalReportingExporter exporter =
                new LocalReportingExporter(reports, lifecycle, services, mapper);
        ReportingReportAccess.Export export =
                new ReportingReportAccess.Export(
                        "ex_missing_owner",
                        "demo.sales",
                        "app.reports",
                        "{\"persistStorage\":true}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        now,
                        now);

        IllegalArgumentException thrown =
                org.junit.jupiter.api.Assertions.assertThrows(
                        IllegalArgumentException.class, () -> exporter.export(export));
        assertTrue(thrown.getMessage().contains("ownerAppCode"));
    }

    @Test
    void persistStorageAddsDownloadPresignWhenRequested() throws Exception {
        ReportingReportService reports = mock(ReportingReportService.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        PluginRuntimeAccess services = mock(PluginRuntimeAccess.class);
        StorageObjectAccess storage = mock(StorageObjectAccess.class);
        ObjectMapper mapper = new ObjectMapper();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(reports.findActive("demo.sales", "app.reports"))
                .thenReturn(
                        Optional.of(
                                new ReportingReportAccess.Report(
                                        "demo.sales",
                                        "Sales",
                                        "app.reports",
                                        "ACTIVE",
                                        1L,
                                        now,
                                        now)));
        when(lifecycle.isRegisteredForOwner("io.framework.storage")).thenReturn(true);
        when(services.resolve(
                        eq(StorageObjectAccess.SERVICE_ID),
                        eq(StorageObjectAccess.CONTRACT_VERSION),
                        eq(StorageObjectAccess.class)))
                .thenReturn(Optional.of(storage));
        when(storage.put(
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        isNull(),
                        isNull(),
                        any(byte[].class)))
                .thenReturn(
                        new StorageObjectAccess.ObjectMeta(
                                "rpt.ex_3",
                                "local.default",
                                "report-export-ex_3",
                                "text/csv",
                                12L,
                                "sha",
                                "app.reports",
                                "ACTIVE",
                                1L,
                                now,
                                now));
        when(storage.presignGet(eq("rpt.ex_3"), eq("app.reports"), isNull(), eq(120)))
                .thenReturn(
                        new StorageObjectAccess.Presign(
                                "http://example/get",
                                "GET",
                                "rpt.ex_3",
                                "local.default",
                                "key",
                                1_700_000_000L));

        LocalReportingExporter exporter =
                new LocalReportingExporter(reports, lifecycle, services, mapper);
        ReportingReportAccess.Export export =
                new ReportingReportAccess.Export(
                        "ex_3",
                        "demo.sales",
                        "app.reports",
                        "{\"persistStorage\":true,\"downloadPresignSeconds\":120,\"ownerAppCode\":\"app.reports\"}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        now,
                        now);

        JsonNode artifact = mapper.readTree(exporter.export(export));
        assertEquals("http://example/get", artifact.path("downloadUrl").asText());
        assertEquals(1_700_000_000L, artifact.path("downloadExpiresAtEpochSeconds").asLong());
    }
}
