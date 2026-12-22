package io.framework.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.reporting.ReportingReportAccess;
import io.framework.api.security.AuthenticatedContext;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 报表：报表目录 + 导出受理（ADR-0049/0055/0081/0135）。
 */
public final class ReportingPluginProvider implements FrameworkPluginProvider {
    public static final String PLUGIN_ID = "io.framework.reporting";

    public static final String REPORT_CONTRIBUTION_KEY = "report";
    public static final String REPORT_NODE_TYPE = "APP.io.framework.reporting/REPORT";
    public static final String ACTION_REPORT_LIST = "reporting.report.list";
    public static final String ACTION_REPORT_GET = "reporting.report.get";
    public static final String ACTION_REPORT_CREATE = "reporting.report.create";
    public static final String ACTION_REPORT_UPDATE = "reporting.report.update";
    public static final String ACTION_REPORT_DISABLE = "reporting.report.disable";
    public static final String ACTION_EXPORT_ACCEPT = "reporting.export.accept";
    public static final String ACTION_EXPORT_GET = "reporting.export.get";

    public static final String SERVICE_REPORT = "framework.reporting.report";

    private final ObjectMapper mapper = new ObjectMapper();
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        return List.of(new NodeContribution(REPORT_CONTRIBUTION_KEY, Map.of(
            ACTION_REPORT_LIST, this::listReports,
            ACTION_REPORT_GET, this::getReport,
            ACTION_REPORT_CREATE, this::createReport,
            ACTION_REPORT_UPDATE, this::updateReport,
            ACTION_REPORT_DISABLE, this::disableReport,
            ACTION_EXPORT_ACCEPT, this::acceptExport,
            ACTION_EXPORT_GET, this::getExport)));
    }

    private JsonNode listReports(JsonNode input, AuthenticatedContext context) {
        List<ReportView> items = reports().listActive().stream().map(ReportView::from).toList();
        return mapper.valueToTree(new ReportListResponse(items));
    }

    private JsonNode getReport(JsonNode input, AuthenticatedContext context) {
        ReportGetRequest request = read(input, ReportGetRequest.class);
        return reports().find(request.reportId())
            .<JsonNode>map(report -> mapper.valueToTree(ReportGetResponse.found(report)))
            .orElseGet(() -> mapper.valueToTree(ReportGetResponse.missing()));
    }

    private JsonNode createReport(JsonNode input, AuthenticatedContext context) {
        ReportCreateRequest request = read(input, ReportCreateRequest.class);
        return mapper.valueToTree(ReportView.from(reports().create(
            request.reportId(), request.displayName())));
    }

    private JsonNode updateReport(JsonNode input, AuthenticatedContext context) {
        ReportUpdateRequest request = read(input, ReportUpdateRequest.class);
        return mapper.valueToTree(ReportView.from(reports().update(
            request.reportId(), request.displayName(), request.expectedRevision())));
    }

    private JsonNode disableReport(JsonNode input, AuthenticatedContext context) {
        ReportDisableRequest request = read(input, ReportDisableRequest.class);
        return mapper.valueToTree(ReportView.from(reports().disable(
            request.reportId(), request.expectedRevision())));
    }

    private JsonNode acceptExport(JsonNode input, AuthenticatedContext context) {
        ExportAcceptRequest request = read(input, ExportAcceptRequest.class);
        if (reports().findActive(request.reportId()).isEmpty())
            throw new IllegalArgumentException("reportId not found or inactive");
        String exportId = request.exportId() == null || request.exportId().isBlank()
            ? "exp_" + UUID.randomUUID()
            : request.exportId();
        String paramsJson = request.params() == null || request.params().isNull()
            ? "{}"
            : request.params().toString();
        ReportingReportAccess.Export stored = reports().appendAccepted(
            exportId, request.reportId(), paramsJson);
        return mapper.valueToTree(new ExportAcceptResponse(
            true, stored.exportId(), stored.reportId(), stored.status()));
    }

    private JsonNode getExport(JsonNode input, AuthenticatedContext context) {
        ExportGetRequest request = read(input, ExportGetRequest.class);
        return reports().findExport(request.exportId())
            .<JsonNode>map(export -> mapper.valueToTree(ExportGetResponse.found(export)))
            .orElseGet(() -> mapper.valueToTree(ExportGetResponse.missing()));
    }

    private ReportingReportAccess reports() {
        return pluginContext.service(SERVICE_REPORT, ReportingReportAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record ReportView(
        String reportId,
        String displayName,
        String status,
        long revision
    ) {
        static ReportView from(ReportingReportAccess.Report report) {
            return new ReportView(
                report.reportId(),
                report.displayName(),
                report.status(),
                report.revision());
        }
    }

    private record ReportListResponse(List<ReportView> items) {}
    private record ReportGetRequest(String reportId) {}
    private record ReportGetResponse(
        boolean found,
        String reportId,
        String displayName,
        String status,
        Long revision
    ) {
        static ReportGetResponse found(ReportingReportAccess.Report report) {
            return new ReportGetResponse(true, report.reportId(), report.displayName(),
                report.status(), report.revision());
        }

        static ReportGetResponse missing() {
            return new ReportGetResponse(false, null, null, null, null);
        }
    }

    private record ReportCreateRequest(String reportId, String displayName) {}
    private record ReportUpdateRequest(String reportId, String displayName, long expectedRevision) {}
    private record ReportDisableRequest(String reportId, long expectedRevision) {}

    private record ExportAcceptRequest(String exportId, String reportId, JsonNode params) {}
    private record ExportAcceptResponse(
        boolean accepted, String exportId, String reportId, String status
    ) {}
    private record ExportGetRequest(String exportId) {}
    private record ExportGetResponse(
        boolean found,
        String exportId,
        String reportId,
        String paramsJson,
        String status,
        String artifactJson,
        String lastError,
        Long revision
    ) {
        static ExportGetResponse found(ReportingReportAccess.Export export) {
            return new ExportGetResponse(true, export.exportId(), export.reportId(),
                export.paramsJson(), export.status(), export.artifactJson(), export.lastError(),
                export.revision());
        }

        static ExportGetResponse missing() {
            return new ExportGetResponse(false, null, null, null, null, null, null, null);
        }
    }
}
