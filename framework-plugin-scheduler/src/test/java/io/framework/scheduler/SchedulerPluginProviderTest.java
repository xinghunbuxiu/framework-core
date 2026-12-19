package io.framework.scheduler;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.scheduler.SchedulerJobAccess;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchedulerPluginProviderTest {
    private final SchedulerPluginProvider provider = new SchedulerPluginProvider();
    private final InMemoryJobs jobs = new InMemoryJobs();
    private final PluginContext context = new PluginContext() {
        @Override
        @SuppressWarnings("unchecked")
        public <T> T service(String serviceId, Class<T> serviceContract) {
            if (SchedulerPluginProvider.SERVICE_JOB.equals(serviceId))
                return (T) jobs;
            throw new IllegalStateException("unexpected " + serviceId);
        }

        @Override public Map<String, String> configuration() { return Map.of(); }
    };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @Test
    void contributesJobNode() {
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, Function.identity()));
        assertEquals(1, byKey.size());
        assertTrue(byKey.get(SchedulerPluginProvider.JOB_CONTRIBUTION_KEY).handlers()
            .containsKey(SchedulerPluginProvider.ACTION_JOB_CREATE));
        assertTrue(byKey.get(SchedulerPluginProvider.JOB_CONTRIBUTION_KEY).handlers()
            .containsKey(SchedulerPluginProvider.ACTION_JOB_UPDATE));
    }

    @Test
    void createsListsUpdatesAndDisablesJobs() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created = handlers.get(SchedulerPluginProvider.ACTION_JOB_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("jobId", "demo.heartbeat")
                .put("displayName", "Heartbeat")
                .put("cronExpression", "0 */5 * * * *"), auth);
        assertEquals("ACTIVE", created.path("status").asText());

        var listed = handlers.get(SchedulerPluginProvider.ACTION_JOB_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var updated = handlers.get(SchedulerPluginProvider.ACTION_JOB_UPDATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("jobId", "demo.heartbeat")
                .put("displayName", "Heartbeat v2")
                .put("cronExpression", "0 */10 * * * *")
                .put("expectedRevision", 1), auth);
        assertEquals("Heartbeat v2", updated.path("displayName").asText());
        assertEquals("0 */10 * * * *", updated.path("cronExpression").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled = handlers.get(SchedulerPluginProvider.ACTION_JOB_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("jobId", "demo.heartbeat")
                .put("expectedRevision", 2), auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertEquals(0, handlers.get(SchedulerPluginProvider.ACTION_JOB_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth).path("items").size());
        assertFalse(handlers.get(SchedulerPluginProvider.ACTION_JOB_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("jobId", "missing"), auth)
            .path("found").asBoolean());
    }

    @Test
    void createsJobWithOptionalFireEvent() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created = handlers.get(SchedulerPluginProvider.ACTION_JOB_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("jobId", "demo.fire")
                .put("displayName", "Fire ping")
                .put("cronExpression", "0 */5 * * * *")
                .put("fireEventTypeId", "framework.ping")
                .set("firePayload", JsonNodeFactory.instance.objectNode().put("from", "scheduler")),
                auth);
        assertEquals("framework.ping", created.path("fireEventTypeId").asText());
        assertTrue(created.path("firePayloadJson").asText().contains("scheduler"));
    }

    private static final class InMemoryJobs implements SchedulerJobAccess {
        private final ConcurrentHashMap<String, Job> rows = new ConcurrentHashMap<>();

        @Override
        public Job create(
            String jobId,
            String displayName,
            String cronExpression,
            String fireEventTypeId,
            String firePayloadJson
        ) {
            Job job = new Job(jobId, displayName, cronExpression, "ACTIVE",
                fireEventTypeId, firePayloadJson, null, null, 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
            rows.put(jobId, job);
            return job;
        }

        @Override
        public Job update(
            String jobId,
            String displayName,
            String cronExpression,
            String fireEventTypeId,
            String firePayloadJson,
            long expectedRevision
        ) {
            Job current = rows.get(jobId);
            if (current == null || current.revision() != expectedRevision
                || !"ACTIVE".equals(current.status()))
                throw new IllegalStateException("Job revision conflict");
            String fireType = fireEventTypeId == null || fireEventTypeId.isBlank()
                ? null : fireEventTypeId;
            String firePayload = fireType == null ? null
                : (firePayloadJson == null || firePayloadJson.isBlank() ? "{}" : firePayloadJson);
            Job next = new Job(jobId, displayName, cronExpression, "ACTIVE",
                fireType, firePayload, current.lastRunAt(), current.lastRunStatus(),
                expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(jobId, next);
            return next;
        }

        @Override
        public Job disable(String jobId, long expectedRevision) {
            Job current = rows.get(jobId);
            Job next = new Job(current.jobId(), current.displayName(), current.cronExpression(),
                "DISABLED", current.fireEventTypeId(), current.firePayloadJson(),
                current.lastRunAt(), current.lastRunStatus(), expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
            rows.put(jobId, next);
            return next;
        }

        @Override
        public List<Job> listActive() {
            return rows.values().stream().filter(job -> "ACTIVE".equals(job.status())).toList();
        }

        @Override
        public Optional<Job> find(String jobId) {
            return Optional.ofNullable(rows.get(jobId));
        }

        @Override
        public Job recordRun(String jobId, long expectedRevision, OffsetDateTime ranAt, String runStatus) {
            Job current = rows.get(jobId);
            Job next = new Job(current.jobId(), current.displayName(), current.cronExpression(),
                current.status(), current.fireEventTypeId(), current.firePayloadJson(),
                ranAt, runStatus, expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
            rows.put(jobId, next);
            return next;
        }
    }
}
