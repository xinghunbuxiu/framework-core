package io.framework.scheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.app.AppScope;
import io.framework.api.app.CallerApps;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.scheduler.SchedulerJobAccess;
import io.framework.api.security.AuthenticatedContext;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SchedulerPluginProviderTest {
    private final SchedulerPluginProvider provider = new SchedulerPluginProvider();
    private final InMemoryJobs jobs = new InMemoryJobs();
    private final PluginContext context =
            new PluginContext() {
                @Override
                @SuppressWarnings("unchecked")
                public <T> T service(String serviceId, Class<T> serviceContract) {
                    if (SchedulerPluginProvider.SERVICE_JOB.equals(serviceId)) return (T) jobs;
                    throw new IllegalStateException("unexpected " + serviceId);
                }

                @Override
                public Map<String, String> configuration() {
                    return Map.of();
                }
            };
    private final AuthenticatedContext auth =
            new AuthenticatedContext(
                    null,
                    null,
                    null,
                    Map.of(
                            CallerApps.ATTR_APP_NODE_ID,
                            UUID.fromString("aaaaaaaa-aaaa-bbbb-cccc-dddddddddddd").toString(),
                            CallerApps.ATTR_APP_CODE,
                            "demo.app"));

    @BeforeEach
    void enterAppScope() {
        AppScope.enter(auth);
    }

    @AfterEach
    void clearAppScope() {
        AppScope.clear();
    }

    @Test
    void contributesJobNode() {
        Map<String, NodeContribution> byKey =
                provider.contribute(context).stream()
                        .collect(
                                Collectors.toMap(
                                        NodeContribution::contributionKey, Function.identity()));
        assertEquals(1, byKey.size());
        assertTrue(
                byKey.get(SchedulerPluginProvider.JOB_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(SchedulerPluginProvider.ACTION_JOB_CREATE));
        assertTrue(
                byKey.get(SchedulerPluginProvider.JOB_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(SchedulerPluginProvider.ACTION_JOB_UPDATE));
        assertTrue(
                byKey.get(SchedulerPluginProvider.JOB_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(SchedulerPluginProvider.ACTION_JOB_RUNS));
    }

    @Test
    void createsListsUpdatesAndDisablesJobs() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created =
                handlers.get(SchedulerPluginProvider.ACTION_JOB_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("jobId", "demo.heartbeat")
                                        .put("displayName", "Heartbeat")
                                        .put("cronExpression", "0 */5 * * * *")
                                        .put("fireEventTypeId", "framework.ping"),
                                auth);
        assertEquals("ACTIVE", created.path("status").asText());
        assertEquals("framework.ping", created.path("fireEventTypeId").asText());
        assertEquals("UTC", created.path("timezone").asText());

        var listed =
                handlers.get(SchedulerPluginProvider.ACTION_JOB_LIST)
                        .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var updated =
                handlers.get(SchedulerPluginProvider.ACTION_JOB_UPDATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("jobId", "demo.heartbeat")
                                        .put("displayName", "Heartbeat v2")
                                        .put("cronExpression", "0 */10 * * * *")
                                        .put("fireEventTypeId", "framework.ping")
                                        .put("timezone", "Asia/Shanghai")
                                        .put("misfirePolicy", "SKIP")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals("Heartbeat v2", updated.path("displayName").asText());
        assertEquals("0 */10 * * * *", updated.path("cronExpression").asText());
        assertEquals("Asia/Shanghai", updated.path("timezone").asText());
        assertEquals("SKIP", updated.path("misfirePolicy").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled =
                handlers.get(SchedulerPluginProvider.ACTION_JOB_DISABLE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("jobId", "demo.heartbeat")
                                        .put("expectedRevision", 2),
                                auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertEquals(
                0,
                handlers.get(SchedulerPluginProvider.ACTION_JOB_LIST)
                        .handle(JsonNodeFactory.instance.objectNode(), auth)
                        .path("items")
                        .size());
        assertFalse(
                handlers.get(SchedulerPluginProvider.ACTION_JOB_GET)
                        .handle(JsonNodeFactory.instance.objectNode().put("jobId", "missing"), auth)
                        .path("found")
                        .asBoolean());
    }

    @Test
    void createsJobWithOptionalFireEventAndGate() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var request =
                JsonNodeFactory.instance
                        .objectNode()
                        .put("jobId", "demo.fire")
                        .put("displayName", "Fire ping")
                        .put("cronExpression", "0 */5 * * * *")
                        .put("fireEventTypeId", "framework.ping")
                        .put("fireGateActionId", "demo.action.run");
        request.set("firePayload", JsonNodeFactory.instance.objectNode().put("from", "scheduler"));
        request.set("fireGatePayload", JsonNodeFactory.instance.objectNode().put("x", 1));
        var created = handlers.get(SchedulerPluginProvider.ACTION_JOB_CREATE).handle(request, auth);
        assertEquals("framework.ping", created.path("fireEventTypeId").asText());
        assertEquals("demo.action.run", created.path("fireGateActionId").asText());
        assertTrue(created.path("firePayloadJson").asText().contains("scheduler"));
        assertTrue(created.path("fireGatePayloadJson").asText().contains("x"));
    }

    @Test
    void listsRuns() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(SchedulerPluginProvider.ACTION_JOB_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("jobId", "demo.runs")
                                .put("displayName", "Runs")
                                .put("cronExpression", "0 */5 * * * *")
                                .put("fireGateActionId", "demo.action.run"),
                        auth);
        jobs.appendRun(
                "run_1",
                "demo.runs",
                "demo.app",
                "OK",
                "GATE",
                OffsetDateTime.now(ZoneOffset.UTC),
                OffsetDateTime.now(ZoneOffset.UTC),
                null);
        var listed =
                handlers.get(SchedulerPluginProvider.ACTION_JOB_RUNS)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("jobId", "demo.runs")
                                        .put("limit", 10),
                                auth);
        assertEquals(1, listed.path("items").size());
        assertEquals("GATE", listed.path("items").get(0).path("fireKind").asText());
    }

    private static final class InMemoryJobs implements SchedulerJobAccess {
        private final ConcurrentHashMap<String, Job> rows = new ConcurrentHashMap<>();
        private final List<Run> runs = new ArrayList<>();

        private static String key(String owner, String id) {
            return owner + "\0" + id;
        }

        private static String owner(String ownerAppCode) {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        }

        private static String blankToNull(String value) {
            return value == null || value.isBlank() ? null : value.trim();
        }

        @Override
        public Job create(
                String jobId,
                String displayName,
                String cronExpression,
                String fireEventTypeId,
                String firePayloadJson,
                String fireGateActionId,
                String fireGatePayloadJson,
                String timezone,
                String misfirePolicy,
                String ownerAppCode) {
            if ((fireEventTypeId == null || fireEventTypeId.isBlank())
                    && (fireGateActionId == null || fireGateActionId.isBlank()))
                throw new IllegalArgumentException("At least one fire target is required");
            String o = owner(ownerAppCode);
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            String zone = timezone == null || timezone.isBlank() ? "UTC" : timezone;
            String misfire =
                    misfirePolicy == null || misfirePolicy.isBlank() ? "FIRE_ONCE" : misfirePolicy;
            Job job =
                    new Job(
                            jobId,
                            displayName,
                            cronExpression,
                            o,
                            "ACTIVE",
                            blankToNull(fireEventTypeId),
                            blankToNull(fireEventTypeId) == null
                                    ? null
                                    : (firePayloadJson == null || firePayloadJson.isBlank()
                                            ? "{}"
                                            : firePayloadJson),
                            blankToNull(fireGateActionId),
                            blankToNull(fireGateActionId) == null
                                    ? null
                                    : (fireGatePayloadJson == null || fireGatePayloadJson.isBlank()
                                            ? "{}"
                                            : fireGatePayloadJson),
                            zone,
                            misfire,
                            now.plusMinutes(5),
                            null,
                            null,
                            null,
                            0,
                            1L,
                            now,
                            now);
            rows.put(key(o, jobId), job);
            return job;
        }

        @Override
        public Job update(
                String jobId,
                String displayName,
                String cronExpression,
                String fireEventTypeId,
                String firePayloadJson,
                String fireGateActionId,
                String fireGatePayloadJson,
                String timezone,
                String misfirePolicy,
                long expectedRevision,
                String ownerAppCode) {
            String o = owner(ownerAppCode);
            Job current = rows.get(key(o, jobId));
            if (current == null
                    || current.revision() != expectedRevision
                    || !"ACTIVE".equals(current.status()))
                throw new IllegalStateException("Job revision conflict");
            if ((fireEventTypeId == null || fireEventTypeId.isBlank())
                    && (fireGateActionId == null || fireGateActionId.isBlank()))
                throw new IllegalArgumentException("At least one fire target is required");
            String zone = timezone == null || timezone.isBlank() ? "UTC" : timezone;
            String misfire =
                    misfirePolicy == null || misfirePolicy.isBlank() ? "FIRE_ONCE" : misfirePolicy;
            Job next =
                    new Job(
                            jobId,
                            displayName,
                            cronExpression,
                            o,
                            "ACTIVE",
                            blankToNull(fireEventTypeId),
                            blankToNull(fireEventTypeId) == null
                                    ? null
                                    : (firePayloadJson == null || firePayloadJson.isBlank()
                                            ? "{}"
                                            : firePayloadJson),
                            blankToNull(fireGateActionId),
                            blankToNull(fireGateActionId) == null
                                    ? null
                                    : (fireGatePayloadJson == null || fireGatePayloadJson.isBlank()
                                            ? "{}"
                                            : fireGatePayloadJson),
                            zone,
                            misfire,
                            current.nextRunAt(),
                            current.lockedUntil(),
                            current.lastRunAt(),
                            current.lastRunStatus(),
                            current.consecutiveFailures(),
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(key(o, jobId), next);
            return next;
        }

        @Override
        public Job disable(String jobId, long expectedRevision, String ownerAppCode) {
            String o = owner(ownerAppCode);
            Job current = rows.get(key(o, jobId));
            Job next =
                    new Job(
                            current.jobId(),
                            current.displayName(),
                            current.cronExpression(),
                            o,
                            "DISABLED",
                            current.fireEventTypeId(),
                            current.firePayloadJson(),
                            current.fireGateActionId(),
                            current.fireGatePayloadJson(),
                            current.timezone(),
                            current.misfirePolicy(),
                            current.nextRunAt(),
                            null,
                            current.lastRunAt(),
                            current.lastRunStatus(),
                            current.consecutiveFailures(),
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(key(o, jobId), next);
            return next;
        }

        @Override
        public List<Job> listActive() {
            return listActive(null);
        }

        @Override
        public List<Job> listActive(String ownerAppCode) {
            String filter =
                    ownerAppCode == null || ownerAppCode.isBlank()
                            ? (AppScope.isBound() ? AppScope.requireOwnerAppCode() : null)
                            : owner(ownerAppCode);
            return rows.values().stream()
                    .filter(job -> "ACTIVE".equals(job.status()))
                    .filter(job -> filter == null || filter.equals(job.ownerAppCode()))
                    .toList();
        }

        @Override
        public Optional<Job> find(String jobId, String ownerAppCode) {
            return Optional.ofNullable(rows.get(key(owner(ownerAppCode), jobId)));
        }

        @Override
        public Optional<Job> claimDue(
                String jobId,
                String ownerAppCode,
                long expectedRevision,
                OffsetDateTime now,
                int leaseSeconds) {
            String o = owner(ownerAppCode);
            Job current = rows.get(key(o, jobId));
            if (current == null || current.revision() != expectedRevision) return Optional.empty();
            Job next =
                    new Job(
                            current.jobId(),
                            current.displayName(),
                            current.cronExpression(),
                            o,
                            current.status(),
                            current.fireEventTypeId(),
                            current.firePayloadJson(),
                            current.fireGateActionId(),
                            current.fireGatePayloadJson(),
                            current.timezone(),
                            current.misfirePolicy(),
                            current.nextRunAt(),
                            now.plusSeconds(leaseSeconds),
                            current.lastRunAt(),
                            current.lastRunStatus(),
                            current.consecutiveFailures(),
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(key(o, jobId), next);
            return Optional.of(next);
        }

        @Override
        public Job recordRun(
                String jobId,
                String ownerAppCode,
                long expectedRevision,
                OffsetDateTime ranAt,
                String runStatus,
                OffsetDateTime nextRunAt,
                int maxConsecutiveFailures) {
            String o = owner(ownerAppCode);
            Job current = rows.get(key(o, jobId));
            int failures = "OK".equals(runStatus) ? 0 : current.consecutiveFailures() + 1;
            String status = current.status();
            if (!"OK".equals(runStatus)
                    && maxConsecutiveFailures > 0
                    && failures >= maxConsecutiveFailures) status = "DISABLED";
            Job next =
                    new Job(
                            current.jobId(),
                            current.displayName(),
                            current.cronExpression(),
                            o,
                            status,
                            current.fireEventTypeId(),
                            current.firePayloadJson(),
                            current.fireGateActionId(),
                            current.fireGatePayloadJson(),
                            current.timezone(),
                            current.misfirePolicy(),
                            nextRunAt,
                            null,
                            ranAt,
                            runStatus,
                            failures,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(key(o, jobId), next);
            return next;
        }

        @Override
        public Job reschedule(
                String jobId,
                String ownerAppCode,
                long expectedRevision,
                OffsetDateTime nextRunAt) {
            String o = owner(ownerAppCode);
            Job current = rows.get(key(o, jobId));
            Job next =
                    new Job(
                            current.jobId(),
                            current.displayName(),
                            current.cronExpression(),
                            o,
                            current.status(),
                            current.fireEventTypeId(),
                            current.firePayloadJson(),
                            current.fireGateActionId(),
                            current.fireGatePayloadJson(),
                            current.timezone(),
                            current.misfirePolicy(),
                            nextRunAt,
                            null,
                            current.lastRunAt(),
                            current.lastRunStatus(),
                            current.consecutiveFailures(),
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(key(o, jobId), next);
            return next;
        }

        @Override
        public Run appendRun(
                String runId,
                String jobId,
                String ownerAppCode,
                String status,
                String fireKind,
                OffsetDateTime startedAt,
                OffsetDateTime finishedAt,
                String error) {
            String o = owner(ownerAppCode);
            Run run = new Run(runId, jobId, o, status, fireKind, startedAt, finishedAt, error);
            runs.add(run);
            return run;
        }

        @Override
        public List<Run> listRuns(String jobId, String ownerAppCode, int limit) {
            String o = owner(ownerAppCode);
            return runs.stream()
                    .filter(run -> run.jobId().equals(jobId) && o.equals(run.ownerAppCode()))
                    .sorted((a, b) -> b.startedAt().compareTo(a.startedAt()))
                    .limit(limit)
                    .toList();
        }
    }
}
