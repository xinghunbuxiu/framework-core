package io.framework.scheduler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.scheduler.SchedulerJobAccess;
import io.framework.api.security.AuthenticatedContext;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 调度中心：持久任务定义（ADR-0036/0043/0076/0131/0167）；进程内 runner 在 Host。 */
public final class SchedulerPluginProvider implements FrameworkPluginProvider {
    @Override
    public java.util.Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of(
                io.framework.scheduler.internal.SchedulerPluginRuntimeConfiguration.class);
    }

    public static final String PLUGIN_ID = "io.framework.scheduler";

    public static final String JOB_CONTRIBUTION_KEY = "job";
    public static final String JOB_NODE_TYPE = "APP.io.framework.scheduler/JOB";
    public static final String ACTION_JOB_LIST = "scheduler.job.list";
    public static final String ACTION_JOB_GET = "scheduler.job.get";
    public static final String ACTION_JOB_CREATE = "scheduler.job.create";
    public static final String ACTION_JOB_UPDATE = "scheduler.job.update";
    public static final String ACTION_JOB_DISABLE = "scheduler.job.disable";
    public static final String ACTION_JOB_RUNS = "scheduler.job.runs";

    public static final String SERVICE_JOB = "framework.scheduler.job";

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
                        JOB_CONTRIBUTION_KEY,
                        Map.of(
                                ACTION_JOB_LIST, this::listJobs,
                                ACTION_JOB_GET, this::getJob,
                                ACTION_JOB_CREATE, this::createJob,
                                ACTION_JOB_UPDATE, this::updateJob,
                                ACTION_JOB_DISABLE, this::disableJob,
                                ACTION_JOB_RUNS, this::listRuns)));
    }

    private JsonNode listJobs(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        List<JobView> items = jobs().listActive(owner).stream().map(JobView::from).toList();
        return mapper.valueToTree(new JobListResponse(items));
    }

    private JsonNode getJob(JsonNode input, AuthenticatedContext context) {
        JobGetRequest request = read(input, JobGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return jobs().find(request.jobId(), owner)
                .<JsonNode>map(job -> mapper.valueToTree(JobGetResponse.found(job)))
                .orElseGet(() -> mapper.valueToTree(JobGetResponse.missing()));
    }

    private JsonNode createJob(JsonNode input, AuthenticatedContext context) {
        JobCreateRequest request = read(input, JobCreateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                JobView.from(
                        jobs().create(
                                        request.jobId(),
                                        request.displayName(),
                                        request.cronExpression(),
                                        request.fireEventTypeId(),
                                        jsonOrNull(request.firePayload()),
                                        request.fireGateActionId(),
                                        jsonOrNull(request.fireGatePayload()),
                                        request.timezone(),
                                        request.misfirePolicy(),
                                        owner)));
    }

    private JsonNode updateJob(JsonNode input, AuthenticatedContext context) {
        JobUpdateRequest request = read(input, JobUpdateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                JobView.from(
                        jobs().update(
                                        request.jobId(),
                                        request.displayName(),
                                        request.cronExpression(),
                                        request.fireEventTypeId(),
                                        jsonOrNull(request.firePayload()),
                                        request.fireGateActionId(),
                                        jsonOrNull(request.fireGatePayload()),
                                        request.timezone(),
                                        request.misfirePolicy(),
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode disableJob(JsonNode input, AuthenticatedContext context) {
        JobDisableRequest request = read(input, JobDisableRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                JobView.from(jobs().disable(request.jobId(), request.expectedRevision(), owner)));
    }

    private JsonNode listRuns(JsonNode input, AuthenticatedContext context) {
        JobRunsRequest request = read(input, JobRunsRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        int limit = request.limit() == null ? 50 : request.limit();
        List<RunView> items =
                jobs().listRuns(request.jobId(), owner, limit).stream().map(RunView::from).toList();
        return mapper.valueToTree(new JobRunsResponse(items));
    }

    private SchedulerJobAccess jobs() {
        return pluginContext.service(SERVICE_JOB, SchedulerJobAccess.class);
    }

    private String jsonOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : node.toString();
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record JobView(
            String jobId,
            String displayName,
            String cronExpression,
            String status,
            String fireEventTypeId,
            String firePayloadJson,
            String fireGateActionId,
            String fireGatePayloadJson,
            String timezone,
            String misfirePolicy,
            String nextRunAt,
            String lastRunAt,
            String lastRunStatus,
            int consecutiveFailures,
            long revision) {
        static JobView from(SchedulerJobAccess.Job job) {
            return new JobView(
                    job.jobId(),
                    job.displayName(),
                    job.cronExpression(),
                    job.status(),
                    job.fireEventTypeId(),
                    job.firePayloadJson(),
                    job.fireGateActionId(),
                    job.fireGatePayloadJson(),
                    job.timezone(),
                    job.misfirePolicy(),
                    job.nextRunAt() == null ? null : job.nextRunAt().toString(),
                    job.lastRunAt() == null ? null : job.lastRunAt().toString(),
                    job.lastRunStatus(),
                    job.consecutiveFailures(),
                    job.revision());
        }
    }

    private record RunView(
            String runId,
            String jobId,
            String status,
            String fireKind,
            String startedAt,
            String finishedAt,
            String error) {
        static RunView from(SchedulerJobAccess.Run run) {
            return new RunView(
                    run.runId(),
                    run.jobId(),
                    run.status(),
                    run.fireKind(),
                    run.startedAt() == null ? null : run.startedAt().toString(),
                    run.finishedAt() == null ? null : run.finishedAt().toString(),
                    run.error());
        }
    }

    private record JobListResponse(List<JobView> items) {}

    private record JobRunsResponse(List<RunView> items) {}

    private record JobGetRequest(String jobId) {}

    private record JobRunsRequest(String jobId, Integer limit) {}

    private record JobGetResponse(
            boolean found,
            String jobId,
            String displayName,
            String cronExpression,
            String status,
            String fireEventTypeId,
            String firePayloadJson,
            String fireGateActionId,
            String fireGatePayloadJson,
            String timezone,
            String misfirePolicy,
            String nextRunAt,
            String lastRunAt,
            String lastRunStatus,
            Integer consecutiveFailures,
            Long revision) {
        static JobGetResponse found(SchedulerJobAccess.Job job) {
            return new JobGetResponse(
                    true,
                    job.jobId(),
                    job.displayName(),
                    job.cronExpression(),
                    job.status(),
                    job.fireEventTypeId(),
                    job.firePayloadJson(),
                    job.fireGateActionId(),
                    job.fireGatePayloadJson(),
                    job.timezone(),
                    job.misfirePolicy(),
                    job.nextRunAt() == null ? null : job.nextRunAt().toString(),
                    job.lastRunAt() == null ? null : job.lastRunAt().toString(),
                    job.lastRunStatus(),
                    job.consecutiveFailures(),
                    job.revision());
        }

        static JobGetResponse missing() {
            return new JobGetResponse(
                    false, null, null, null, null, null, null, null, null, null, null, null, null,
                    null, null, null);
        }
    }

    private record JobCreateRequest(
            String jobId,
            String displayName,
            String cronExpression,
            String fireEventTypeId,
            JsonNode firePayload,
            String fireGateActionId,
            JsonNode fireGatePayload,
            String timezone,
            String misfirePolicy) {}

    private record JobUpdateRequest(
            String jobId,
            String displayName,
            String cronExpression,
            String fireEventTypeId,
            JsonNode firePayload,
            String fireGateActionId,
            JsonNode fireGatePayload,
            String timezone,
            String misfirePolicy,
            long expectedRevision) {}

    private record JobDisableRequest(String jobId, long expectedRevision) {}
}
