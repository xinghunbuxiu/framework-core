package io.framework.reporting.internal;

import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.app.AppScope;
import io.framework.api.reporting.ReportingReportAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 报表与导出执行账本（ADR-0049/0055/0062/0081/0135/0163）。 */
@Service
public class ReportingReportService implements ReportingReportAccess {
    private static final Pattern REPORT_ID =
            Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    private static final Table<?> REPORT = DSL.table(DSL.name("fw_plugin_reporting_report"));
    private static final Field<String> REPORT_ID_COL =
            DSL.field(DSL.name("report_id"), String.class);
    private static final Field<String> DISPLAY_NAME =
            DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> OWNER_APP =
            DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> EXPORT = DSL.table(DSL.name("fw_plugin_reporting_export"));
    private static final Field<String> EXPORT_ID = DSL.field(DSL.name("export_id"), String.class);
    private static final Field<JSONB> PARAMS_JSON = DSL.field(DSL.name("params_json"), JSONB.class);
    private static final Field<JSONB> ARTIFACT_JSON =
            DSL.field(DSL.name("artifact_json"), JSONB.class);
    private static final Field<String> LAST_ERROR = DSL.field(DSL.name("last_error"), String.class);

    private final DSLContext dsl;

    public ReportingReportService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public Report create(String reportId, String displayName, String ownerAppCode) {
        String id = requireId(reportId);
        String name = requireDisplayName(displayName);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (dsl.fetchExists(
                dsl.selectOne().from(REPORT).where(OWNER_APP.eq(owner).and(REPORT_ID_COL.eq(id)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Report already exists");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.insertInto(REPORT)
                .set(REPORT_ID_COL, id)
                .set(DISPLAY_NAME, name)
                .set(OWNER_APP, owner)
                .set(STATUS, ReportingCodes.STATUS_ACTIVE)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Report update(
            String reportId, String displayName, long expectedRevision, String ownerAppCode) {
        String id = requireId(reportId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        requireActiveReportForUpdate(id, owner, expectedRevision);
        String name = requireDisplayName(displayName);
        int updated =
                dsl.update(REPORT)
                        .set(DISPLAY_NAME, name)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(REPORT_ID_COL.eq(id))
                                        .and(STATUS.eq(ReportingCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Report revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Report disable(String reportId, long expectedRevision, String ownerAppCode) {
        String id = requireId(reportId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        requireActiveReportForUpdate(id, owner, expectedRevision);
        int updated =
                dsl.update(REPORT)
                        .set(STATUS, ReportingCodes.STATUS_DISABLED)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(REPORT_ID_COL.eq(id))
                                        .and(STATUS.eq(ReportingCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Report revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Report> listActive() {
        return listActive(null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Report> listActive(String ownerAppCode) {
        var condition = STATUS.eq(ReportingCodes.STATUS_ACTIVE);
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null) condition = condition.and(OWNER_APP.eq(ownerFilter));
        return dsl.selectFrom(REPORT)
                .where(condition)
                .orderBy(OWNER_APP.asc(), REPORT_ID_COL.asc())
                .fetch(this::mapReport);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Report> find(String reportId, String ownerAppCode) {
        String id = requireId(reportId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(REPORT)
                                .where(OWNER_APP.eq(owner).and(REPORT_ID_COL.eq(id)))
                                .fetchOne())
                .map(this::mapReport);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Report> findActive(String reportId, String ownerAppCode) {
        return find(reportId, ownerAppCode)
                .filter(report -> ReportingCodes.STATUS_ACTIVE.equals(report.status()));
    }

    @Override
    @Transactional
    public Export appendAccepted(
            String exportId, String reportId, String ownerAppCode, String paramsJson) {
        String eid = requireExportId(exportId);
        String report = requireId(reportId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (findActive(report, owner).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "reportId not found or inactive");
        String params = requireParams(paramsJson);
        if (dsl.fetchExists(
                dsl.selectOne().from(EXPORT).where(OWNER_APP.eq(owner).and(EXPORT_ID.eq(eid)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Export already exists");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.insertInto(EXPORT)
                .set(EXPORT_ID, eid)
                .set(REPORT_ID_COL, report)
                .set(OWNER_APP, owner)
                .set(PARAMS_JSON, JSONB.valueOf(params))
                .set(STATUS, ReportingCodes.EXPORT_ACCEPTED)
                .setNull(ARTIFACT_JSON)
                .setNull(LAST_ERROR)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return findExport(eid, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Export> findExport(String exportId, String ownerAppCode) {
        String eid = requireExportId(exportId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(EXPORT)
                                .where(OWNER_APP.eq(owner).and(EXPORT_ID.eq(eid)))
                                .fetchOne())
                .map(this::mapExport);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Export> listAccepted(int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(EXPORT)
                .where(STATUS.eq(ReportingCodes.EXPORT_ACCEPTED))
                .orderBy(CREATED_AT.asc())
                .limit(limit)
                .fetch(this::mapExport);
    }

    @Override
    @Transactional
    public Export markCompleted(
            String exportId, String ownerAppCode, long expectedRevision, String artifactJson) {
        String eid = requireExportId(exportId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String artifact = requireParams(artifactJson);
        int updated =
                dsl.update(EXPORT)
                        .set(STATUS, ReportingCodes.EXPORT_COMPLETED)
                        .set(ARTIFACT_JSON, JSONB.valueOf(artifact))
                        .setNull(LAST_ERROR)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(EXPORT_ID.eq(eid))
                                        .and(STATUS.eq(ReportingCodes.EXPORT_ACCEPTED))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Export revision conflict");
        return findExport(eid, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Export markFailed(
            String exportId, String ownerAppCode, long expectedRevision, String error) {
        String eid = requireExportId(exportId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String truncated = truncateError(error);
        int updated =
                dsl.update(EXPORT)
                        .set(STATUS, ReportingCodes.EXPORT_FAILED)
                        .set(LAST_ERROR, truncated)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(EXPORT_ID.eq(eid))
                                        .and(STATUS.eq(ReportingCodes.EXPORT_ACCEPTED))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Export revision conflict");
        return findExport(eid, owner).orElseThrow();
    }

    /** Ownership before status/revision — no probe oracle. */
    private void requireActiveReportForUpdate(String id, String owner, long expectedRevision) {
        Report current =
                find(id, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Report not found"));
        if (!ReportingCodes.STATUS_ACTIVE.equals(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Report is not active");
        if (current.revision() != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Report revision conflict");
    }

    private Report mapReport(Record row) {
        return new Report(
                row.get(REPORT_ID_COL),
                row.get(DISPLAY_NAME),
                row.get(OWNER_APP),
                row.get(STATUS),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private Export mapExport(Record row) {
        JSONB params = row.get(PARAMS_JSON);
        JSONB artifact = row.get(ARTIFACT_JSON);
        return new Export(
                row.get(EXPORT_ID),
                row.get(REPORT_ID_COL),
                row.get(OWNER_APP),
                params == null ? "{}" : params.data(),
                row.get(STATUS),
                artifact == null ? null : artifact.data(),
                row.get(LAST_ERROR),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private static String requireId(String reportId) {
        if (reportId == null || !REPORT_ID.matcher(reportId).matches())
            throw new IllegalArgumentException("Invalid reportId");
        return reportId;
    }

    /** ADR-0167: AppScope 绑定时强制本 App；未绑定须显式 owner。 */
    private static String requireOwnerAppCode(String ownerAppCode) {
        try {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        } catch (AppScope.AppScopeRequiredException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        } catch (AppScope.AppScopeMismatchException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    private static String resolveOwnerFilter(String ownerAppCode) {
        if (AppScope.isBound()) return requireOwnerAppCode(ownerAppCode);
        if (ownerAppCode == null || ownerAppCode.isBlank()) return null;
        return ownerAppCode.trim();
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank() || displayName.length() > 200)
            throw new IllegalArgumentException("displayName is required (max 200)");
        return displayName.trim();
    }

    private static String requireExportId(String exportId) {
        if (exportId == null || exportId.isBlank() || exportId.length() > 64)
            throw new IllegalArgumentException("exportId is required (max 64)");
        return exportId.trim();
    }

    private static String requireParams(String paramsJson) {
        if (paramsJson == null || paramsJson.isBlank()) return "{}";
        if (paramsJson.length() > 1_048_576)
            throw new IllegalArgumentException("paramsJson exceeds 1MiB");
        return paramsJson;
    }

    private static String truncateError(String error) {
        if (error == null || error.isBlank()) return null;
        String trimmed = error.trim();
        return trimmed.length() <= 1000 ? trimmed : trimmed.substring(0, 1000);
    }
}
