package io.framework.reporting.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.reporting.ReportingReportAccess;
import io.framework.api.storage.StorageObjectAccess;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** 本地导出：CSV/JSON 制品；可选落盘 Storage 与短时下载预签名（ADR-0135/0144/0154）。 */
@Component
public class LocalReportingExporter {
    private static final String STORAGE_PLUGIN_ID = "io.framework.storage";
    private static final String FORMAT_CSV = "csv";
    private static final String FORMAT_JSON = "json";
    private static final Pattern OBJECT_ID =
            Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    private final ReportingReportAccess reports;
    private final PluginRuntimeAccess exclusiveHostStores;
    private final PluginRuntimeAccess services;
    private final ObjectMapper mapper;

    public LocalReportingExporter(
            ReportingReportService reports,
            PluginRuntimeAccess exclusiveHostStores,
            PluginRuntimeAccess services,
            ObjectMapper mapper) {
        this.reports = reports;
        this.exclusiveHostStores = exclusiveHostStores;
        this.services = services;
        this.mapper = mapper;
    }

    public String export(ReportingReportAccess.Export export) {
        if (export == null) throw new IllegalArgumentException("export is required");
        String owner = export.ownerAppCode();
        if (owner == null || owner.isBlank())
            throw new IllegalStateException("export ownerAppCode is required");
        ReportingReportAccess.Report report =
                reports.findActive(export.reportId(), owner)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "report inactive: " + export.reportId()));
        JsonNode params;
        try {
            params =
                    mapper.readTree(
                            export.paramsJson() == null || export.paramsJson().isBlank()
                                    ? "{}"
                                    : export.paramsJson());
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid paramsJson", exception);
        }
        String format = params.path("format").asText(FORMAT_CSV).trim().toLowerCase(Locale.ROOT);
        String generatedAt = OffsetDateTime.now(ZoneOffset.UTC).toString();
        String body;
        String contentType;
        if (FORMAT_JSON.equals(format)) {
            ObjectNode payload = mapper.createObjectNode();
            payload.put("reportId", report.reportId());
            payload.put("displayName", report.displayName());
            payload.put("generatedAt", generatedAt);
            payload.set("params", params);
            payload.putArray("rows").addObject().put("row", 1).put("value", "local-export");
            body = payload.toString();
            contentType = "application/json";
        } else {
            body =
                    "reportId,displayName,generatedAt\n"
                            + csv(report.reportId())
                            + ","
                            + csv(report.displayName())
                            + ","
                            + csv(generatedAt)
                            + "\n";
            contentType = "text/csv";
            format = FORMAT_CSV;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ObjectNode artifact = mapper.createObjectNode();
        artifact.put("backend", "local");
        artifact.put("format", format);
        artifact.put("contentType", contentType);
        artifact.put("byteLength", bytes.length);
        artifact.put("contentBase64", Base64.getEncoder().encodeToString(bytes));
        if (params.path("persistStorage").asBoolean(false)) {
            StoragePersist persisted = persistToStorage(export, params, contentType, bytes);
            artifact.put("storageObjectId", persisted.objectId());
            if (persisted.downloadUrl() != null) {
                artifact.put("downloadUrl", persisted.downloadUrl());
                artifact.put(
                        "downloadExpiresAtEpochSeconds", persisted.downloadExpiresAtEpochSeconds());
            }
        }
        return artifact.toString();
    }

    private StoragePersist persistToStorage(
            ReportingReportAccess.Export export,
            JsonNode params,
            String contentType,
            byte[] bytes) {
        // Must be stamped at reporting.export.accept from CallerApps (ADR-0161); never trust client
        // default.
        String owner = textOrNull(params, "ownerAppCode");
        if (owner == null)
            throw new IllegalArgumentException(
                    "params.ownerAppCode is required for persistStorage (stamped at export.accept)");
        if (!exclusiveHostStores.isRegisteredForOwner(STORAGE_PLUGIN_ID))
            throw new IllegalStateException(
                    "Storage plugin inactive; cannot persistStorage for export "
                            + export.exportId());
        StorageObjectAccess storage =
                services.resolve(
                                StorageObjectAccess.SERVICE_ID,
                                StorageObjectAccess.CONTRACT_VERSION,
                                StorageObjectAccess.class)
                        .orElseThrow(
                                () -> new IllegalStateException("Storage object SPI unavailable"));
        String objectId = textOrNull(params, "storageObjectId");
        if (objectId == null) objectId = sanitizeObjectId("rpt." + export.exportId());
        if (!OBJECT_ID.matcher(objectId).matches())
            throw new IllegalArgumentException("Invalid storageObjectId");
        String providerId = textOrNull(params, "providerId");
        String displayName = "report-export-" + export.exportId();
        StorageObjectAccess.ObjectMeta meta =
                storage.put(objectId, displayName, contentType, owner, providerId, null, bytes);
        int expireSeconds = params.path("downloadPresignSeconds").asInt(0);
        if (expireSeconds <= 0) return new StoragePersist(meta.objectId(), null, 0L);
        if (expireSeconds > 3600)
            throw new IllegalArgumentException("downloadPresignSeconds must be 1..3600");
        StorageObjectAccess.Presign presign =
                storage.presignGet(meta.objectId(), meta.ownerAppCode(), null, expireSeconds);
        return new StoragePersist(meta.objectId(), presign.url(), presign.expiresAtEpochSeconds());
    }

    private record StoragePersist(
            String objectId, String downloadUrl, long downloadExpiresAtEpochSeconds) {}

    private static String sanitizeObjectId(String raw) {
        String cleaned = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", ".");
        if (cleaned.isEmpty() || !Character.isLetter(cleaned.charAt(0))) cleaned = "r" + cleaned;
        return cleaned.length() > 128 ? cleaned.substring(0, 128) : cleaned;
    }

    private static String textOrNull(JsonNode params, String field) {
        JsonNode value = params.get(field);
        if (value == null || value.isNull() || !value.isTextual() || value.asText().isBlank())
            return null;
        return value.asText().trim();
    }

    private static String csv(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n"))
            return "\"" + value.replace("\"", "\"\"") + "\"";
        return value;
    }
}
