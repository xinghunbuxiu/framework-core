package io.framework.core.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.reporting.ReportingReportAccess;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LocalReportingExporterTest {

    @Test
    void generatesCsvArtifact() throws Exception {
        ReportingReportService reports = mock(ReportingReportService.class);
        ObjectMapper mapper = new ObjectMapper();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(reports.findActive("demo.sales")).thenReturn(Optional.of(
            new ReportingReportAccess.Report("demo.sales", "Sales", "ACTIVE", 1L, now, now)));
        LocalReportingExporter exporter = new LocalReportingExporter(reports, mapper);
        ReportingReportAccess.Export export = new ReportingReportAccess.Export(
            "ex_1", "demo.sales", "{}", "ACCEPTED", null, null, 1L, now, now);

        JsonNode artifact = mapper.readTree(exporter.export(export));
        assertEquals("local", artifact.path("backend").asText());
        assertEquals("csv", artifact.path("format").asText());
        String decoded = new String(
            Base64.getDecoder().decode(artifact.path("contentBase64").asText()),
            StandardCharsets.UTF_8);
        assertTrue(decoded.contains("demo.sales"));
        assertTrue(decoded.contains("Sales"));
    }
}
