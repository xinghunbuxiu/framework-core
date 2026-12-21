package io.framework.reporting;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.reporting.ReportingReportAccess;
import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportingPluginProviderTest {
    private final ReportingPluginProvider provider = new ReportingPluginProvider();
    private final InMemoryReports reports = new InMemoryReports();
    private final PluginContext context = new PluginContext() {
        @Override
        @SuppressWarnings("unchecked")
        public <T> T service(String serviceId, Class<T> serviceContract) {
            if (ReportingPluginProvider.SERVICE_REPORT.equals(serviceId))
                return (T) reports;
            throw new IllegalStateException("unexpected " + serviceId);
        }

        @Override public Map<String, String> configuration() { return Map.of(); }
    };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @Test
    void contributesReportNode() {
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, Function.identity()));
        assertEquals(1, byKey.size());
        Map<String, ?> handlers = byKey.get(ReportingPluginProvider.REPORT_CONTRIBUTION_KEY).handlers();
        assertTrue(handlers.containsKey(ReportingPluginProvider.ACTION_REPORT_CREATE));
        assertTrue(handlers.containsKey(ReportingPluginProvider.ACTION_REPORT_UPDATE));
        assertTrue(handlers.containsKey(ReportingPluginProvider.ACTION_EXPORT_ACCEPT));
        assertTrue(handlers.containsKey(ReportingPluginProvider.ACTION_EXPORT_GET));
    }

    @Test
    void createsListsUpdatesAndDisablesReports() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created = handlers.get(ReportingPluginProvider.ACTION_REPORT_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("reportId", "demo.daily")
                .put("displayName", "Daily"), auth);
        assertEquals("ACTIVE", created.path("status").asText());

        var listed = handlers.get(ReportingPluginProvider.ACTION_REPORT_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var updated = handlers.get(ReportingPluginProvider.ACTION_REPORT_UPDATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("reportId", "demo.daily")
                .put("displayName", "Daily v2")
                .put("expectedRevision", 1), auth);
        assertEquals("Daily v2", updated.path("displayName").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled = handlers.get(ReportingPluginProvider.ACTION_REPORT_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("reportId", "demo.daily")
                .put("expectedRevision", 2), auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertEquals(0, handlers.get(ReportingPluginProvider.ACTION_REPORT_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth).path("items").size());
        assertFalse(handlers.get(ReportingPluginProvider.ACTION_REPORT_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("reportId", "missing"), auth)
            .path("found").asBoolean());
    }

    @Test
    void acceptsAndGetsExports() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(ReportingPluginProvider.ACTION_REPORT_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("reportId", "demo.daily")
                .put("displayName", "Daily"), auth);

        var accepted = handlers.get(ReportingPluginProvider.ACTION_EXPORT_ACCEPT)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("exportId", "exp_001")
                .put("reportId", "demo.daily")
                .set("params", JsonNodeFactory.instance.objectNode().put("day", "2026-12-17")), auth);
        assertTrue(accepted.path("accepted").asBoolean());
        assertEquals("exp_001", accepted.path("exportId").asText());
        assertEquals("ACCEPTED", accepted.path("status").asText());

        var got = handlers.get(ReportingPluginProvider.ACTION_EXPORT_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("exportId", "exp_001"), auth);
        assertTrue(got.path("found").asBoolean());
        assertTrue(got.path("paramsJson").asText().contains("\"day\""));

        assertFalse(handlers.get(ReportingPluginProvider.ACTION_EXPORT_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("exportId", "missing"), auth)
            .path("found").asBoolean());
    }

    @Test
    void rejectsAcceptOnInactiveReport() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(ReportingPluginProvider.ACTION_REPORT_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("reportId", "demo.disabled")
                .put("displayName", "Disabled"), auth);
        handlers.get(ReportingPluginProvider.ACTION_REPORT_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("reportId", "demo.disabled")
                .put("expectedRevision", 1), auth);

        assertThrows(IllegalArgumentException.class, () ->
            handlers.get(ReportingPluginProvider.ACTION_EXPORT_ACCEPT)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("reportId", "demo.disabled"), auth));
    }

    private static final class InMemoryReports implements ReportingReportAccess {
        private final ConcurrentHashMap<String, Report> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Export> exports = new ConcurrentHashMap<>();

        @Override
        public Report create(String reportId, String displayName) {
            Report report = new Report(reportId, displayName, "ACTIVE", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
            rows.put(reportId, report);
            return report;
        }

        @Override
        public Report update(String reportId, String displayName, long expectedRevision) {
            Report current = rows.get(reportId);
            if (current == null || current.revision() != expectedRevision
                || !"ACTIVE".equals(current.status()))
                throw new IllegalStateException("Report revision conflict");
            Report next = new Report(current.reportId(), displayName,
                "ACTIVE", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(reportId, next);
            return next;
        }

        @Override
        public Report disable(String reportId, long expectedRevision) {
            Report current = rows.get(reportId);
            Report next = new Report(current.reportId(), current.displayName(),
                "DISABLED", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(reportId, next);
            return next;
        }

        @Override
        public List<Report> listActive() {
            return rows.values().stream().filter(report -> "ACTIVE".equals(report.status())).toList();
        }

        @Override
        public Optional<Report> find(String reportId) {
            return Optional.ofNullable(rows.get(reportId));
        }

        @Override
        public Optional<Report> findActive(String reportId) {
            return find(reportId).filter(report -> "ACTIVE".equals(report.status()));
        }

        @Override
        public Export appendAccepted(String exportId, String reportId, String paramsJson) {
            Export export = new Export(exportId, reportId, paramsJson, "ACCEPTED", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
            exports.put(exportId, export);
            return export;
        }

        @Override
        public Optional<Export> findExport(String exportId) {
            return Optional.ofNullable(exports.get(exportId));
        }

        @Override
        public List<Export> listAccepted(int limit) {
            return exports.values().stream()
                .filter(export -> "ACCEPTED".equals(export.status()))
                .limit(limit)
                .toList();
        }

        @Override
        public Export markCompleted(String exportId, long expectedRevision) {
            return transition(exportId, expectedRevision, "COMPLETED");
        }

        @Override
        public Export markFailed(String exportId, long expectedRevision) {
            return transition(exportId, expectedRevision, "FAILED");
        }

        private Export transition(String exportId, long expectedRevision, String toStatus) {
            Export current = exports.get(exportId);
            if (current == null || current.revision() != expectedRevision
                || !"ACCEPTED".equals(current.status()))
                throw new IllegalStateException("Export revision conflict");
            Export next = new Export(current.exportId(), current.reportId(), current.paramsJson(),
                toStatus, expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            exports.put(exportId, next);
            return next;
        }
    }
}
