package io.framework.api.reporting;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 报表：报表目录 + 导出执行账本（ADR-0049/0055/0062/0081/0135/0163）。
 *
 * <p>服务标识：{@code framework.reporting.report} / {@code 1.0.0}。
 *
 * <p>{@code reportId}/{@code exportId} 在 APP 内唯一；Gate 必须传 CallerApp owner。
 */
public interface ReportingReportAccess {
    String SERVICE_ID = "framework.reporting.report";
    String CONTRACT_VERSION = "1.0.0";

    record Report(
            String reportId,
            String displayName,
            String ownerAppCode,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record Export(
            String exportId,
            String reportId,
            String ownerAppCode,
            String paramsJson,
            String status,
            String artifactJson,
            String lastError,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    Report create(String reportId, String displayName, String ownerAppCode);

    Report update(String reportId, String displayName, long expectedRevision, String ownerAppCode);

    Report disable(String reportId, long expectedRevision, String ownerAppCode);

    /**
     * Host-internal enumeration of all ACTIVE reports（含跨 APP）。 Gate 必须用 {@link
     * #listActive(String)}。
     */
    List<Report> listActive();

    /** 按归属过滤 ACTIVE reports；Gate 路径必填 {@code ownerAppCode}。 */
    List<Report> listActive(String ownerAppCode);

    Optional<Report> find(String reportId, String ownerAppCode);

    Optional<Report> findActive(String reportId, String ownerAppCode);

    Export appendAccepted(String exportId, String reportId, String ownerAppCode, String paramsJson);

    Optional<Export> findExport(String exportId, String ownerAppCode);

    List<Export> listAccepted(int limit);

    Export markCompleted(
            String exportId, String ownerAppCode, long expectedRevision, String artifactJson);

    Export markFailed(String exportId, String ownerAppCode, long expectedRevision, String error);
}
