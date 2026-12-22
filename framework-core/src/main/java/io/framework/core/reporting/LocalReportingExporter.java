package io.framework.core.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.reporting.ReportingReportAccess;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;

/**
 * 本地导出：生成可验证的 CSV/JSON 制品（ADR-0135）。非 BI 引擎；证明 Runner 有真实副作用。
 */
@Component
public class LocalReportingExporter {
    private final ReportingReportAccess reports;
    private final ObjectMapper mapper;

    public LocalReportingExporter(ReportingReportService reports, ObjectMapper mapper) {
        this.reports = reports;
        this.mapper = mapper;
    }

    public String export(ReportingReportAccess.Export export) {
        if (export == null)
            throw new IllegalArgumentException("export is required");
        ReportingReportAccess.Report report = reports.findActive(export.reportId())
            .orElseThrow(() -> new IllegalStateException("report inactive: " + export.reportId()));
        JsonNode params;
        try {
            params = mapper.readTree(
                export.paramsJson() == null || export.paramsJson().isBlank() ? "{}" : export.paramsJson());
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid paramsJson", exception);
        }
        String format = params.path("format").asText("csv").trim().toLowerCase();
        String generatedAt = OffsetDateTime.now(ZoneOffset.UTC).toString();
        String body;
        String contentType;
        if ("json".equals(format)) {
            ObjectNode payload = mapper.createObjectNode();
            payload.put("reportId", report.reportId());
            payload.put("displayName", report.displayName());
            payload.put("generatedAt", generatedAt);
            payload.set("params", params);
            payload.putArray("rows")
                .addObject()
                .put("row", 1)
                .put("value", "local-export");
            body = payload.toString();
            contentType = "application/json";
        } else {
            body = "reportId,displayName,generatedAt\n"
                + csv(report.reportId()) + ","
                + csv(report.displayName()) + ","
                + csv(generatedAt) + "\n";
            contentType = "text/csv";
            format = "csv";
        }
        ObjectNode artifact = mapper.createObjectNode();
        artifact.put("backend", "local");
        artifact.put("format", format);
        artifact.put("contentType", contentType);
        artifact.put("byteLength", body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        artifact.put("contentBase64", Base64.getEncoder().encodeToString(
            body.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return artifact.toString();
    }

    private static String csv(String value) {
        if (value == null)
            return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n"))
            return "\"" + value.replace("\"", "\"\"") + "\"";
        return value;
    }
}
