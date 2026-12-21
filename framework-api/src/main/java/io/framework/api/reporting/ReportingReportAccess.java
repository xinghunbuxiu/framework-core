package io.framework.api.reporting;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 报表：报表目录 + 导出受理账本 + LOCAL 完成（ADR-0049/0055/0062/0081）。
 *
 * <p>服务标识：{@code framework.reporting.report} / {@code 1.0.0}。
 */
public interface ReportingReportAccess {

    record Report(
        String reportId,
        String displayName,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record Export(
        String exportId,
        String reportId,
        String paramsJson,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    Report create(String reportId, String displayName);

    Report update(String reportId, String displayName, long expectedRevision);

    Report disable(String reportId, long expectedRevision);

    List<Report> listActive();

    Optional<Report> find(String reportId);

    Optional<Report> findActive(String reportId);

    Export appendAccepted(String exportId, String reportId, String paramsJson);

    Optional<Export> findExport(String exportId);

    List<Export> listAccepted(int limit);

    Export markCompleted(String exportId, long expectedRevision);

    Export markFailed(String exportId, long expectedRevision);
}
