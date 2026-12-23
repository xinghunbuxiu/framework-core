package io.framework.reporting;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.app.CallerApps;
import io.framework.api.organization.OrganizationDirectoryAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.reporting.ReportingReportAccess;
import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
    private final InMemoryDirectory directory = new InMemoryDirectory();
    private final PluginContext context = new PluginContext() {
        @Override
        @SuppressWarnings("unchecked")
        public <T> T service(String serviceId, Class<T> serviceContract) {
            if (ReportingPluginProvider.SERVICE_REPORT.equals(serviceId))
                return (T) reports;
            if (ReportingPluginProvider.SERVICE_ORGANIZATION.equals(serviceId))
                return (T) directory;
            throw new IllegalStateException("unexpected " + serviceId);
        }

        @Override public Map<String, String> configuration() { return Map.of(); }
    };
    private static final UUID APP_NODE = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
    private static final String OWNER = "app.reports";
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
    private final AuthenticatedContext callerAuth = new AuthenticatedContext(null, null, null, Map.of(
        CallerApps.ATTR_APP_NODE_ID, APP_NODE.toString(),
        CallerApps.ATTR_APP_CODE, OWNER));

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
        assertTrue(handlers.containsKey(ReportingPluginProvider.ACTION_EXPORT_CANCEL));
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
    void acceptsExportWithUnitIdWhenDataScopeAllows() {
        directory.allow("human-alice", "unit.store.a");
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(ReportingPluginProvider.ACTION_REPORT_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("reportId", "demo.daily")
                .put("displayName", "Daily"), auth);

        var accepted = handlers.get(ReportingPluginProvider.ACTION_EXPORT_ACCEPT)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("exportId", "exp_scope_ok")
                .put("reportId", "demo.daily")
                .set("params", JsonNodeFactory.instance.objectNode()
                    .put("unitId", "unit.store.a")
                    .put("humanRef", "human-alice")), callerAuth);
        assertTrue(accepted.path("accepted").asBoolean());
    }

    @Test
    void deniesExportWithUnitIdWhenDataScopeRejects() {
        directory.allow("human-alice", "unit.store.a");
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(ReportingPluginProvider.ACTION_REPORT_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("reportId", "demo.daily")
                .put("displayName", "Daily"), auth);

        assertThrows(IllegalArgumentException.class, () ->
            handlers.get(ReportingPluginProvider.ACTION_EXPORT_ACCEPT)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("exportId", "exp_scope_deny")
                    .put("reportId", "demo.daily")
                    .set("params", JsonNodeFactory.instance.objectNode()
                        .put("unitId", "unit.store.b")
                        .put("humanRef", "human-alice")), callerAuth));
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
                .set("params", JsonNodeFactory.instance.objectNode().put("day", "2026-12-17")), callerAuth);
        assertTrue(accepted.path("accepted").asBoolean());
        assertEquals("exp_001", accepted.path("exportId").asText());
        assertEquals("ACCEPTED", accepted.path("status").asText());

        var got = handlers.get(ReportingPluginProvider.ACTION_EXPORT_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("exportId", "exp_001"), callerAuth);
        assertTrue(got.path("found").asBoolean());
        assertTrue(got.path("paramsJson").asText().contains("\"day\""));
        assertTrue(got.path("paramsJson").asText().contains("\"ownerAppCode\":\"" + OWNER + "\""));

        assertFalse(handlers.get(ReportingPluginProvider.ACTION_EXPORT_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("exportId", "missing"), callerAuth)
            .path("found").asBoolean());

        var cancelled = handlers.get(ReportingPluginProvider.ACTION_EXPORT_CANCEL)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("exportId", "exp_001")
                .put("expectedRevision", 1), callerAuth);
        assertTrue(cancelled.path("cancelled").asBoolean());
        assertEquals("FAILED", cancelled.path("status").asText());
        assertEquals("CANCELLED", cancelled.path("lastError").asText());
    }

    @Test
    void stampsTrustedOwnerAndOverwritesClientOwnerAppCode() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(ReportingPluginProvider.ACTION_REPORT_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("reportId", "demo.daily")
                .put("displayName", "Daily"), auth);

        handlers.get(ReportingPluginProvider.ACTION_EXPORT_ACCEPT)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("exportId", "exp_stamp")
                .put("reportId", "demo.daily")
                .set("params", JsonNodeFactory.instance.objectNode()
                    .put("persistStorage", true)
                    .put("ownerAppCode", "victim.app")), callerAuth);

        var got = handlers.get(ReportingPluginProvider.ACTION_EXPORT_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("exportId", "exp_stamp"), callerAuth);
        assertTrue(got.path("found").asBoolean());
        assertTrue(got.path("paramsJson").asText().contains("\"ownerAppCode\":\"" + OWNER + "\""));
        assertFalse(got.path("paramsJson").asText().contains("victim.app"));
    }

    @Test
    void getAndCancelHideForeignOrUnscopedExports() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(ReportingPluginProvider.ACTION_REPORT_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("reportId", "demo.daily")
                .put("displayName", "Daily"), auth);

        handlers.get(ReportingPluginProvider.ACTION_EXPORT_ACCEPT)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("exportId", "exp_owner")
                .put("reportId", "demo.daily")
                .set("params", JsonNodeFactory.instance.objectNode()), callerAuth);

        AuthenticatedContext otherApp = new AuthenticatedContext(null, null, null, Map.of(
            CallerApps.ATTR_APP_NODE_ID, UUID.fromString("bbbbbbbb-bbbb-cccc-dddd-eeeeeeeeeeee").toString(),
            CallerApps.ATTR_APP_CODE, "other.app"));

        assertFalse(handlers.get(ReportingPluginProvider.ACTION_EXPORT_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("exportId", "exp_owner"), otherApp)
            .path("found").asBoolean());

        assertThrows(IllegalArgumentException.class, () ->
            handlers.get(ReportingPluginProvider.ACTION_EXPORT_CANCEL)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("exportId", "exp_owner")
                    .put("expectedRevision", 1), otherApp));

        assertThrows(CallerApps.CallerAppRequiredException.class, () ->
            handlers.get(ReportingPluginProvider.ACTION_EXPORT_GET)
                .handle(JsonNodeFactory.instance.objectNode().put("exportId", "exp_owner"), auth));
    }

    @Test
    void rejectsExportAcceptWithoutCallerApp() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(ReportingPluginProvider.ACTION_REPORT_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("reportId", "demo.daily")
                .put("displayName", "Daily"), auth);

        assertThrows(CallerApps.CallerAppRequiredException.class, () ->
            handlers.get(ReportingPluginProvider.ACTION_EXPORT_ACCEPT)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("exportId", "exp_no_caller")
                    .put("reportId", "demo.daily")
                    .set("params", JsonNodeFactory.instance.objectNode()), auth));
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
                    .put("reportId", "demo.disabled"), callerAuth));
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
            Export export = new Export(exportId, reportId, paramsJson, "ACCEPTED",
                null, null, 1L, OffsetDateTime.now(), OffsetDateTime.now());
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
        public Export markCompleted(String exportId, long expectedRevision, String artifactJson) {
            Export current = exports.get(exportId);
            Export next = new Export(current.exportId(), current.reportId(), current.paramsJson(),
                "COMPLETED", artifactJson, null, expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
            exports.put(exportId, next);
            return next;
        }

        @Override
        public Export markFailed(String exportId, long expectedRevision, String error) {
            Export current = exports.get(exportId);
            Export next = new Export(current.exportId(), current.reportId(), current.paramsJson(),
                "FAILED", null, error, expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
            exports.put(exportId, next);
            return next;
        }
    }

    /** Minimal DataScope stub for Reporting export accept (ADR-0140). */
    private static final class InMemoryDirectory implements OrganizationDirectoryAccess {
        private final Set<String> allowed = ConcurrentHashMap.newKeySet();

        void allow(String humanRef, String unitId) {
            allowed.add(humanRef + "|" + unitId);
        }

        @Override
        public boolean resolveAllowed(String humanRef, String unitId) {
            return allowed.contains(humanRef + "|" + unitId);
        }

        @Override public Unit create(String unitId, String unitKind, String displayName, String parentUnitId) {
            throw new UnsupportedOperationException();
        }
        @Override public Unit update(String unitId, String displayName, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public Unit disable(String unitId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public Unit bindFrameworkNode(String unitId, String frameworkNodeId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public Unit clearFrameworkNode(String unitId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public Unit materializeParentRelation(String unitId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public List<Unit> listActive(String parentUnitId, String unitKind) {
            return List.of();
        }
        @Override public Optional<Unit> findActive(String unitId) {
            return Optional.empty();
        }
        @Override public Optional<Unit> findAny(String unitId) {
            return Optional.empty();
        }
        @Override public Member bindMember(String memberId, String humanRef, String unitId) {
            throw new UnsupportedOperationException();
        }
        @Override public Member disableMember(String memberId, long expectedRevision) {
            throw new UnsupportedOperationException();
        }
        @Override public Optional<Member> findMember(String memberId) {
            return Optional.empty();
        }
        @Override public List<Member> listMembers(String humanRefOrNull, String unitIdOrNull) {
            return List.of();
        }
        @Override public DataScope setDataScope(
            String scopeId, String memberId, String scopeKind, String unitIdsJson
        ) {
            throw new UnsupportedOperationException();
        }
        @Override public Optional<DataScope> findActiveDataScope(String memberId) {
            return Optional.empty();
        }
        @Override public List<String> listAllowedUnits(String humanRef) {
            return List.of();
        }
    }
}
