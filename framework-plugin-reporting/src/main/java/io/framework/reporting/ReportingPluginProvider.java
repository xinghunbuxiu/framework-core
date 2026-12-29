package io.framework.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.app.AppScope;
import io.framework.api.organization.OrganizationDirectoryAccess;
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
 * 报表：报表目录 + 导出受理（ADR-0049/0055/0081/0135/0140）。 Gate Action 授权 ≠ DataScope；params.unitId 时须
 * resolveAllowed。
 */
public final class ReportingPluginProvider implements FrameworkPluginProvider {
    @Override
    public java.util.Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of(
                io.framework.reporting.internal.ReportingPluginRuntimeConfiguration.class);
    }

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
    public static final String ACTION_EXPORT_CANCEL = "reporting.export.cancel";

    public static final String SERVICE_REPORT = "framework.reporting.report";
    public static final String SERVICE_ORGANIZATION = "framework.organization.directory";
    private static final String STATUS_ACCEPTED = "ACCEPTED";

    private final ObjectMapper mapper = new ObjectMapper();
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        return List.of(
                new NodeContribution(
                        REPORT_CONTRIBUTION_KEY,
                        Map.of(
                                ACTION_REPORT_LIST, this::listReports,
                                ACTION_REPORT_GET, this::getReport,
                                ACTION_REPORT_CREATE, this::createReport,
                                ACTION_REPORT_UPDATE, this::updateReport,
                                ACTION_REPORT_DISABLE, this::disableReport,
                                ACTION_EXPORT_ACCEPT, this::acceptExport,
                                ACTION_EXPORT_GET, this::getExport,
                                ACTION_EXPORT_CANCEL, this::cancelExport)));
    }

    private JsonNode listReports(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        List<ReportView> items =
                reports().listActive(owner).stream().map(ReportView::from).toList();
        return mapper.valueToTree(new ReportListResponse(items));
    }

    private JsonNode getReport(JsonNode input, AuthenticatedContext context) {
        ReportGetRequest request = read(input, ReportGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return reports()
                .find(request.reportId(), owner)
                .<JsonNode>map(report -> mapper.valueToTree(ReportGetResponse.found(report)))
                .orElseGet(() -> mapper.valueToTree(ReportGetResponse.missing()));
    }

    private JsonNode createReport(JsonNode input, AuthenticatedContext context) {
        ReportCreateRequest request = read(input, ReportCreateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                ReportView.from(
                        reports().create(request.reportId(), request.displayName(), owner)));
    }

    private JsonNode updateReport(JsonNode input, AuthenticatedContext context) {
        ReportUpdateRequest request = read(input, ReportUpdateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                ReportView.from(
                        reports()
                                .update(
                                        request.reportId(),
                                        request.displayName(),
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode disableReport(JsonNode input, AuthenticatedContext context) {
        ReportDisableRequest request = read(input, ReportDisableRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                ReportView.from(
                        reports().disable(request.reportId(), request.expectedRevision(), owner)));
    }

    private JsonNode acceptExport(JsonNode input, AuthenticatedContext context) {
        // Async completion has no AuthenticatedContext — stamp trusted owner here (ADR-0161/0163).
        String owner = AppScope.requireOwnerAppCode();
        ExportAcceptRequest request = read(input, ExportAcceptRequest.class);
        if (reports().findActive(request.reportId(), owner).isEmpty())
            throw new IllegalArgumentException("reportId not found or inactive");
        ObjectNode params = stampOwnerAppCode(request.params(), owner);
        requireDataScopeIfUnitClaimed(params, context);
        String exportId =
                request.exportId() == null || request.exportId().isBlank()
                        ? "exp_" + UUID.randomUUID()
                        : request.exportId();
        String paramsJson = params.toString();
        ReportingReportAccess.Export stored =
                reports().appendAccepted(exportId, request.reportId(), owner, paramsJson);
        return mapper.valueToTree(
                new ExportAcceptResponse(
                        true, stored.exportId(), stored.reportId(), stored.status()));
    }

    /** 覆盖客户端伪造的 {@code ownerAppCode}；异步导出只信任此字段。 */
    ObjectNode stampOwnerAppCode(JsonNode params, String ownerAppCode) {
        ObjectNode stamped;
        if (params == null || params.isNull() || params.isMissingNode()) {
            stamped = mapper.createObjectNode();
        } else if (params instanceof ObjectNode objectNode) {
            stamped = objectNode.deepCopy();
        } else {
            stamped = mapper.createObjectNode();
        }
        stamped.put("ownerAppCode", ownerAppCode);
        return stamped;
    }

    /**
     * 当 params 声明 {@code unitId} 时，须经 Organization DataScope 允许（ADR-0140）。 无 unitId
     * 时保持向后兼容（不强制组织插件）。
     */
    void requireDataScopeIfUnitClaimed(JsonNode params, AuthenticatedContext context) {
        String unitId = textField(params, "unitId");
        if (unitId == null) return;
        String humanRef = textField(params, "humanRef");
        if (humanRef == null && context != null && context.humanNodeId() != null)
            humanRef = context.humanNodeId().toString();
        if (humanRef == null)
            throw new IllegalArgumentException("humanRef is required when params.unitId is set");
        OrganizationDirectoryAccess directory;
        try {
            directory =
                    pluginContext.service(SERVICE_ORGANIZATION, OrganizationDirectoryAccess.class);
        } catch (RuntimeException exception) {
            throw new IllegalStateException(
                    "params.unitId requires framework.organization.directory "
                            + "(BLOCKED until io.framework.organization ACTIVE)",
                    exception);
        }
        if (!directory.resolveAllowed(humanRef, unitId))
            throw new IllegalArgumentException("DataScope denied for unitId=" + unitId);
    }

    private static String textField(JsonNode params, String field) {
        if (params == null || !params.has(field) || params.get(field).isNull()) return null;
        String value = params.get(field).asText();
        return value == null || value.isBlank() ? null : value.trim();
    }

    private JsonNode getExport(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        ExportGetRequest request = read(input, ExportGetRequest.class);
        return reports()
                .findExport(request.exportId(), owner)
                .<JsonNode>map(export -> mapper.valueToTree(ExportGetResponse.found(export)))
                .orElseGet(() -> mapper.valueToTree(ExportGetResponse.missing()));
    }

    private JsonNode cancelExport(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        ExportCancelRequest request = read(input, ExportCancelRequest.class);
        if (request.exportId() == null || request.exportId().isBlank())
            throw new IllegalArgumentException("exportId is required");
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        ReportingReportAccess.Export current =
                reports()
                        .findExport(request.exportId(), owner)
                        .orElseThrow(() -> new IllegalArgumentException("export not found"));
        if (!STATUS_ACCEPTED.equals(current.status()))
            throw new IllegalArgumentException("export is not ACCEPTED");
        ReportingReportAccess.Export failed =
                reports()
                        .markFailed(
                                request.exportId(), owner, request.expectedRevision(), "CANCELLED");
        return mapper.valueToTree(
                new ExportCancelResponse(
                        true,
                        failed.exportId(),
                        failed.status(),
                        failed.lastError(),
                        failed.revision()));
    }

    private ReportingReportAccess reports() {
        return pluginContext.service(SERVICE_REPORT, ReportingReportAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record ReportView(String reportId, String displayName, String status, long revision) {
        static ReportView from(ReportingReportAccess.Report report) {
            return new ReportView(
                    report.reportId(), report.displayName(), report.status(), report.revision());
        }
    }

    private record ReportListResponse(List<ReportView> items) {}

    private record ReportGetRequest(String reportId) {}

    private record ReportGetResponse(
            boolean found, String reportId, String displayName, String status, Long revision) {
        static ReportGetResponse found(ReportingReportAccess.Report report) {
            return new ReportGetResponse(
                    true,
                    report.reportId(),
                    report.displayName(),
                    report.status(),
                    report.revision());
        }

        static ReportGetResponse missing() {
            return new ReportGetResponse(false, null, null, null, null);
        }
    }

    private record ReportCreateRequest(String reportId, String displayName) {}

    private record ReportUpdateRequest(
            String reportId, String displayName, long expectedRevision) {}

    private record ReportDisableRequest(String reportId, long expectedRevision) {}

    private record ExportAcceptRequest(String exportId, String reportId, JsonNode params) {}

    private record ExportAcceptResponse(
            boolean accepted, String exportId, String reportId, String status) {}

    private record ExportGetRequest(String exportId) {}

    private record ExportGetResponse(
            boolean found,
            String exportId,
            String reportId,
            String paramsJson,
            String status,
            String artifactJson,
            String lastError,
            Long revision) {
        static ExportGetResponse found(ReportingReportAccess.Export export) {
            return new ExportGetResponse(
                    true,
                    export.exportId(),
                    export.reportId(),
                    export.paramsJson(),
                    export.status(),
                    export.artifactJson(),
                    export.lastError(),
                    export.revision());
        }

        static ExportGetResponse missing() {
            return new ExportGetResponse(false, null, null, null, null, null, null, null);
        }
    }

    private record ExportCancelRequest(String exportId, Long expectedRevision) {}

    private record ExportCancelResponse(
            boolean cancelled, String exportId, String status, String lastError, long revision) {}
}
