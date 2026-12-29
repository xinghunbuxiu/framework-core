package io.framework.workflow.internal;

import static org.jooq.impl.DSL.currentOffsetDateTime;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 工作流定义图、实例执行与任务账本（ADR-0047/0053/0060/0079/0133/0167）。 */
@Service
public class WorkflowDefinitionService implements WorkflowDefinitionAccess {
    private static final Pattern DEFINITION_ID =
            Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");
    private static final Set<String> STEP_STATUSES =
            Set.of(WorkflowCodes.STEP_OK, WorkflowCodes.STEP_FAILED, WorkflowCodes.STEP_WAITING);

    private static final Table<?> DEFINITION = DSL.table(DSL.name("fw_plugin_workflow_definition"));
    private static final Field<String> DEFINITION_ID_COL =
            DSL.field(DSL.name("definition_id"), String.class);
    private static final Field<String> DISPLAY_NAME =
            DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> OWNER_APP =
            DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<JSONB> GRAPH_JSON = DSL.field(DSL.name("graph_json"), JSONB.class);
    private static final Field<Integer> GRAPH_VERSION =
            DSL.field(DSL.name("graph_version"), Integer.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> INSTANCE = DSL.table(DSL.name("fw_plugin_workflow_instance"));
    private static final Field<String> INSTANCE_ID =
            DSL.field(DSL.name("instance_id"), String.class);
    private static final Field<String> BUSINESS_KEY =
            DSL.field(DSL.name("business_key"), String.class);
    private static final Field<JSONB> INPUT_JSON = DSL.field(DSL.name("input_json"), JSONB.class);
    private static final Field<String> CURRENT_NODE_ID =
            DSL.field(DSL.name("current_node_id"), String.class);
    private static final Field<JSONB> CONTEXT_JSON =
            DSL.field(DSL.name("context_json"), JSONB.class);
    private static final Field<Integer> INSTANCE_GRAPH_VERSION =
            DSL.field(DSL.name("graph_version"), Integer.class);
    private static final Field<OffsetDateTime> LOCKED_UNTIL =
            DSL.field(DSL.name("locked_until"), OffsetDateTime.class);

    private static final Table<?> STEP = DSL.table(DSL.name("fw_plugin_workflow_step"));
    private static final Field<String> STEP_ID = DSL.field(DSL.name("step_id"), String.class);
    private static final Field<String> NODE_ID = DSL.field(DSL.name("node_id"), String.class);
    private static final Field<String> NODE_TYPE = DSL.field(DSL.name("node_type"), String.class);
    private static final Field<JSONB> DETAIL_JSON = DSL.field(DSL.name("detail_json"), JSONB.class);

    private static final Table<?> TASK = DSL.table(DSL.name("fw_plugin_workflow_task"));
    private static final Field<String> TASK_ID = DSL.field(DSL.name("task_id"), String.class);
    private static final Field<String> ASSIGNEE_REF =
            DSL.field(DSL.name("assignee_ref"), String.class);
    private static final Field<JSONB> OUTPUT_JSON = DSL.field(DSL.name("output_json"), JSONB.class);
    private static final Field<OffsetDateTime> COMPLETED_AT =
            DSL.field(DSL.name("completed_at"), OffsetDateTime.class);

    private final DSLContext dsl;
    private final ObjectMapper mapper;
    private final ObjectProvider<WorkflowExecutionEngine> engine;

    public WorkflowDefinitionService(
            DSLContext dsl, ObjectMapper mapper, ObjectProvider<WorkflowExecutionEngine> engine) {
        this.dsl = dsl;
        this.mapper = mapper;
        this.engine = engine;
    }

    @Override
    @Transactional
    public Definition create(
            String definitionId, String displayName, String graphJson, String ownerAppCode) {
        String id = requireId(definitionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String name = requireDisplayName(displayName);
        String graph = requireGraph(graphJson);
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(DEFINITION)
                        .where(OWNER_APP.eq(owner).and(DEFINITION_ID_COL.eq(id)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Definition already exists");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.insertInto(DEFINITION)
                .set(DEFINITION_ID_COL, id)
                .set(DISPLAY_NAME, name)
                .set(OWNER_APP, owner)
                .set(STATUS, WorkflowCodes.STATUS_ACTIVE)
                .set(GRAPH_JSON, JSONB.valueOf(graph))
                .set(GRAPH_VERSION, 1)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Definition update(
            String definitionId,
            String displayName,
            String graphJson,
            long expectedRevision,
            String ownerAppCode) {
        String id = requireId(definitionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String name = requireDisplayName(displayName);
        Definition current =
                find(id, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Definition not found"));
        String graph =
                graphJson == null || graphJson.isBlank()
                        ? current.graphJson()
                        : requireGraph(graphJson);
        boolean graphChanged = !graph.equals(current.graphJson());
        int nextGraphVersion = graphChanged ? current.graphVersion() + 1 : current.graphVersion();
        int updated =
                dsl.update(DEFINITION)
                        .set(DISPLAY_NAME, name)
                        .set(GRAPH_JSON, JSONB.valueOf(graph))
                        .set(GRAPH_VERSION, nextGraphVersion)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(DEFINITION_ID_COL.eq(id))
                                        .and(STATUS.eq(WorkflowCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Definition revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Definition disable(String definitionId, long expectedRevision, String ownerAppCode) {
        String id = requireId(definitionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated =
                dsl.update(DEFINITION)
                        .set(STATUS, WorkflowCodes.STATUS_DISABLED)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(DEFINITION_ID_COL.eq(id))
                                        .and(STATUS.eq(WorkflowCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Definition revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Definition> listActive() {
        return listActive(null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Definition> listActive(String ownerAppCode) {
        var condition = STATUS.eq(WorkflowCodes.STATUS_ACTIVE);
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null) condition = condition.and(OWNER_APP.eq(ownerFilter));
        return dsl.selectFrom(DEFINITION)
                .where(condition)
                .orderBy(OWNER_APP.asc(), DEFINITION_ID_COL.asc())
                .fetch(this::mapDefinition);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Definition> find(String definitionId, String ownerAppCode) {
        String id = requireId(definitionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(DEFINITION)
                                .where(OWNER_APP.eq(owner).and(DEFINITION_ID_COL.eq(id)))
                                .fetchOne())
                .map(this::mapDefinition);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Definition> findActive(String definitionId, String ownerAppCode) {
        return find(definitionId, ownerAppCode)
                .filter(definition -> WorkflowCodes.STATUS_ACTIVE.equals(definition.status()));
    }

    @Override
    @Transactional
    public Instance appendAccepted(
            String instanceId,
            String definitionId,
            String ownerAppCode,
            String businessKey,
            String inputJson) {
        String iid = requireInstanceId(instanceId);
        String definition = requireId(definitionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        Definition active =
                findActive(definition, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.BAD_REQUEST,
                                                "definitionId not found or inactive"));
        String key = optionalBusinessKey(businessKey);
        String input = requireJson(inputJson, "inputJson");
        if (dsl.fetchExists(
                dsl.selectOne().from(INSTANCE).where(OWNER_APP.eq(owner).and(INSTANCE_ID.eq(iid)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Instance already exists");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.insertInto(INSTANCE)
                .set(INSTANCE_ID, iid)
                .set(DEFINITION_ID_COL, definition)
                .set(OWNER_APP, owner)
                .set(BUSINESS_KEY, key)
                .set(INPUT_JSON, JSONB.valueOf(input))
                .set(STATUS, WorkflowCodes.INSTANCE_ACCEPTED)
                .setNull(CURRENT_NODE_ID)
                .set(CONTEXT_JSON, JSONB.valueOf(input))
                .set(GRAPH_JSON, JSONB.valueOf(active.graphJson()))
                .set(INSTANCE_GRAPH_VERSION, active.graphVersion())
                .setNull(LOCKED_UNTIL)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return findInstance(iid, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Instance> findInstance(String instanceId, String ownerAppCode) {
        String iid = requireInstanceId(instanceId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(INSTANCE)
                                .where(OWNER_APP.eq(owner).and(INSTANCE_ID.eq(iid)))
                                .fetchOne())
                .map(this::mapInstance);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Instance> listAccepted(int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(INSTANCE)
                .where(STATUS.eq(WorkflowCodes.INSTANCE_ACCEPTED))
                .orderBy(CREATED_AT.asc())
                .limit(limit)
                .fetch(this::mapInstance);
    }

    @Override
    @Transactional
    public Optional<Instance> claimRunning(
            String instanceId,
            String ownerAppCode,
            long expectedRevision,
            OffsetDateTime now,
            int leaseSeconds) {
        String iid = requireInstanceId(instanceId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        if (now == null) throw new IllegalArgumentException("now is required");
        if (leaseSeconds < 5 || leaseSeconds > 600)
            throw new IllegalArgumentException("leaseSeconds must be 5..600");
        Instance current =
                findInstance(iid, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Instance not found"));
        String graphJson =
                current.graphJson() == null || current.graphJson().isBlank()
                        ? find(current.definitionId(), owner)
                                .map(Definition::graphJson)
                                .orElse(DEFAULT_GRAPH_JSON)
                        : current.graphJson();
        WorkflowGraph graph = WorkflowGraph.parse(mapper, graphJson);
        String startId = graph.start().id();
        int updated =
                dsl.update(INSTANCE)
                        .set(STATUS, WorkflowCodes.INSTANCE_RUNNING)
                        .set(CURRENT_NODE_ID, startId)
                        .set(LOCKED_UNTIL, now.plusSeconds(leaseSeconds))
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(INSTANCE_ID.eq(iid))
                                        .and(STATUS.eq(WorkflowCodes.INSTANCE_ACCEPTED))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1) return Optional.empty();
        return findInstance(iid, owner);
    }

    @Override
    @Transactional
    public Instance markWaiting(
            String instanceId,
            String ownerAppCode,
            long expectedRevision,
            String currentNodeId,
            String contextJson) {
        return updateRunningState(
                instanceId,
                ownerAppCode,
                expectedRevision,
                WorkflowCodes.INSTANCE_WAITING,
                currentNodeId,
                contextJson);
    }

    @Override
    @Transactional
    public Instance markCompleted(
            String instanceId, String ownerAppCode, long expectedRevision, String contextJson) {
        return updateRunningState(
                instanceId,
                ownerAppCode,
                expectedRevision,
                WorkflowCodes.INSTANCE_COMPLETED,
                null,
                contextJson);
    }

    @Override
    @Transactional
    public Instance markFailed(
            String instanceId, String ownerAppCode, long expectedRevision, String detail) {
        String iid = requireInstanceId(instanceId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated =
                dsl.update(INSTANCE)
                        .set(STATUS, WorkflowCodes.INSTANCE_FAILED)
                        .setNull(LOCKED_UNTIL)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(INSTANCE_ID.eq(iid))
                                        .and(
                                                STATUS.in(
                                                        WorkflowCodes.INSTANCE_ACCEPTED,
                                                        WorkflowCodes.INSTANCE_RUNNING,
                                                        WorkflowCodes.INSTANCE_WAITING))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Instance revision conflict");
        if (detail != null && !detail.isBlank()) {
            appendStep(
                    "step_" + java.util.UUID.randomUUID(),
                    iid,
                    owner,
                    "engine",
                    "ENGINE",
                    WorkflowCodes.STEP_FAILED,
                    "{\"error\":\"" + detail.replace("\"", "'") + "\"}");
        }
        return findInstance(iid, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Instance resumeRunning(
            String instanceId,
            String ownerAppCode,
            long expectedRevision,
            String currentNodeId,
            String contextJson) {
        String iid = requireInstanceId(instanceId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String node = requireNodeId(currentNodeId);
        String context = requireJson(contextJson, "contextJson");
        int updated =
                dsl.update(INSTANCE)
                        .set(STATUS, WorkflowCodes.INSTANCE_RUNNING)
                        .set(CURRENT_NODE_ID, node)
                        .set(CONTEXT_JSON, JSONB.valueOf(context))
                        .setNull(LOCKED_UNTIL)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(INSTANCE_ID.eq(iid))
                                        .and(STATUS.eq(WorkflowCodes.INSTANCE_WAITING))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Instance revision conflict");
        return findInstance(iid, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Instance advanceNode(
            String instanceId,
            String ownerAppCode,
            long expectedRevision,
            String currentNodeId,
            String contextJson) {
        return updateRunningState(
                instanceId,
                ownerAppCode,
                expectedRevision,
                WorkflowCodes.INSTANCE_RUNNING,
                currentNodeId,
                contextJson);
    }

    @Override
    @Transactional
    public Step appendStep(
            String stepId,
            String instanceId,
            String ownerAppCode,
            String nodeId,
            String nodeType,
            String status,
            String detailJson) {
        if (stepId == null || stepId.isBlank() || stepId.length() > 64)
            throw new IllegalArgumentException("stepId is required (max 64)");
        String iid = requireInstanceId(instanceId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String node = requireNodeId(nodeId);
        if (nodeType == null || nodeType.isBlank() || nodeType.length() > 32)
            throw new IllegalArgumentException("nodeType is required (max 32)");
        if (!STEP_STATUSES.contains(status))
            throw new IllegalArgumentException("Invalid step status");
        String detail = detailJson == null || detailJson.isBlank() ? null : detailJson;
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.insertInto(STEP)
                .set(STEP_ID, stepId.trim())
                .set(INSTANCE_ID, iid)
                .set(OWNER_APP, owner)
                .set(NODE_ID, node)
                .set(NODE_TYPE, nodeType.trim())
                .set(STATUS, status)
                .set(DETAIL_JSON, detail == null ? null : JSONB.valueOf(detail))
                .set(CREATED_AT, now)
                .execute();
        return new Step(stepId.trim(), iid, owner, node, nodeType.trim(), status, detail, now);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Step> listSteps(String instanceId, String ownerAppCode, int limit) {
        String iid = requireInstanceId(instanceId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (limit < 1 || limit > 200) throw new IllegalArgumentException("limit must be 1..200");
        return dsl.selectFrom(STEP)
                .where(OWNER_APP.eq(owner).and(INSTANCE_ID.eq(iid)))
                .orderBy(CREATED_AT.asc())
                .limit(limit)
                .fetch(
                        row -> {
                            JSONB detail = row.get(DETAIL_JSON);
                            return new Step(
                                    row.get(STEP_ID),
                                    row.get(INSTANCE_ID),
                                    row.get(OWNER_APP),
                                    row.get(NODE_ID),
                                    row.get(NODE_TYPE),
                                    row.get(STATUS),
                                    detail == null ? null : detail.data(),
                                    row.get(CREATED_AT));
                        });
    }

    @Override
    @Transactional
    public Task appendTask(
            String taskId,
            String instanceId,
            String ownerAppCode,
            String nodeId,
            String assigneeRef) {
        if (taskId == null || taskId.isBlank() || taskId.length() > 64)
            throw new IllegalArgumentException("taskId is required (max 64)");
        String iid = requireInstanceId(instanceId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String node = requireNodeId(nodeId);
        String assignee = assigneeRef == null || assigneeRef.isBlank() ? null : assigneeRef.trim();
        if (assignee != null && assignee.length() > 200)
            throw new IllegalArgumentException("assigneeRef max 200");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.insertInto(TASK)
                .set(TASK_ID, taskId.trim())
                .set(INSTANCE_ID, iid)
                .set(OWNER_APP, owner)
                .set(NODE_ID, node)
                .set(STATUS, WorkflowCodes.TASK_OPEN)
                .set(ASSIGNEE_REF, assignee)
                .setNull(OUTPUT_JSON)
                .set(CREATED_AT, now)
                .setNull(COMPLETED_AT)
                .execute();
        return new Task(
                taskId.trim(),
                iid,
                owner,
                node,
                WorkflowCodes.TASK_OPEN,
                assignee,
                null,
                now,
                null);
    }

    @Override
    @Transactional
    public Task completeTask(String taskId, String ownerAppCode, String outputJson) {
        if (taskId == null || taskId.isBlank())
            throw new IllegalArgumentException("taskId is required");
        String owner = requireOwnerAppCode(ownerAppCode);
        String output = requireJson(outputJson == null ? "{}" : outputJson, "outputJson");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int updated =
                dsl.update(TASK)
                        .set(STATUS, WorkflowCodes.TASK_COMPLETED)
                        .set(OUTPUT_JSON, JSONB.valueOf(output))
                        .set(COMPLETED_AT, now)
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(TASK_ID.eq(taskId.trim()))
                                        .and(STATUS.eq(WorkflowCodes.TASK_OPEN)))
                        .execute();
        if (updated != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Task not open");
        return findTask(taskId.trim(), owner).orElseThrow();
    }

    @Override
    public Instance completeTaskAndContinue(String taskId, String ownerAppCode, String outputJson) {
        WorkflowExecutionEngine execution = engine.getIfAvailable();
        if (execution == null)
            throw new IllegalStateException("WorkflowExecutionEngine is not configured");
        return execution.completeHumanTask(taskId, ownerAppCode, outputJson);
    }

    @Override
    @Transactional
    public Instance rejectTaskAndFail(String taskId, String ownerAppCode, String reasonJson) {
        if (taskId == null || taskId.isBlank())
            throw new IllegalArgumentException("taskId is required");
        String owner = requireOwnerAppCode(ownerAppCode);
        String reason =
                requireJson(
                        reasonJson == null || reasonJson.isBlank() ? "{}" : reasonJson,
                        "reasonJson");
        Task task =
                findTask(taskId.trim(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Task not found"));
        if (!WorkflowCodes.TASK_OPEN.equals(task.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Task not open");
        Instance waiting =
                findInstance(task.instanceId(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Instance not found"));
        if (!WorkflowCodes.INSTANCE_WAITING.equals(waiting.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Instance is not WAITING");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int taskUpdated =
                dsl.update(TASK)
                        .set(STATUS, WorkflowCodes.TASK_REJECTED)
                        .set(OUTPUT_JSON, JSONB.valueOf(reason))
                        .set(COMPLETED_AT, now)
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(TASK_ID.eq(task.taskId()))
                                        .and(STATUS.eq(WorkflowCodes.TASK_OPEN)))
                        .execute();
        if (taskUpdated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Task not open");
        appendStep(
                "step_" + java.util.UUID.randomUUID(),
                waiting.instanceId(),
                owner,
                task.nodeId(),
                WorkflowCodes.NODE_HUMAN,
                WorkflowCodes.STEP_FAILED,
                "{\"rejected\":true,\"taskId\":\"" + task.taskId() + "\"}");
        return markFailed(
                waiting.instanceId(), owner, waiting.revision(), "task rejected: " + task.taskId());
    }

    @Override
    @Transactional
    public Instance cancelInstance(
            String instanceId, String ownerAppCode, long expectedRevision, String reasonJson) {
        String iid = requireInstanceId(instanceId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String reason =
                requireJson(
                        reasonJson == null || reasonJson.isBlank() ? "{}" : reasonJson,
                        "reasonJson");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int updated =
                dsl.update(INSTANCE)
                        .set(STATUS, WorkflowCodes.INSTANCE_CANCELLED)
                        .setNull(LOCKED_UNTIL)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, now)
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(INSTANCE_ID.eq(iid))
                                        .and(
                                                STATUS.in(
                                                        WorkflowCodes.INSTANCE_ACCEPTED,
                                                        WorkflowCodes.INSTANCE_RUNNING,
                                                        WorkflowCodes.INSTANCE_WAITING))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Instance revision conflict");
        dsl.update(TASK)
                .set(STATUS, WorkflowCodes.TASK_REJECTED)
                .set(OUTPUT_JSON, JSONB.valueOf(reason))
                .set(COMPLETED_AT, now)
                .where(
                        OWNER_APP
                                .eq(owner)
                                .and(INSTANCE_ID.eq(iid))
                                .and(STATUS.eq(WorkflowCodes.TASK_OPEN)))
                .execute();
        appendStep(
                "step_" + java.util.UUID.randomUUID(),
                iid,
                owner,
                "engine",
                "ENGINE",
                WorkflowCodes.STEP_FAILED,
                "{\"cancelled\":true,\"reason\":" + reason + "}");
        return findInstance(iid, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Task> listOpenTasksCreatedBefore(OffsetDateTime cutoff, int limit) {
        if (cutoff == null) throw new IllegalArgumentException("cutoff is required");
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(TASK)
                .where(STATUS.eq(WorkflowCodes.TASK_OPEN).and(CREATED_AT.lt(cutoff)))
                .orderBy(CREATED_AT.asc())
                .limit(limit)
                .fetch(this::mapTask);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Task> findTask(String taskId, String ownerAppCode) {
        if (taskId == null || taskId.isBlank())
            throw new IllegalArgumentException("taskId is required");
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(TASK)
                                .where(OWNER_APP.eq(owner).and(TASK_ID.eq(taskId.trim())))
                                .fetchOne())
                .map(this::mapTask);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Task> findOpenTask(String instanceId, String nodeId, String ownerAppCode) {
        String iid = requireInstanceId(instanceId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String node = requireNodeId(nodeId);
        return Optional.ofNullable(
                        dsl.selectFrom(TASK)
                                .where(
                                        OWNER_APP
                                                .eq(owner)
                                                .and(INSTANCE_ID.eq(iid))
                                                .and(NODE_ID.eq(node))
                                                .and(STATUS.eq(WorkflowCodes.TASK_OPEN)))
                                .orderBy(CREATED_AT.desc())
                                .limit(1)
                                .fetchOne())
                .map(this::mapTask);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Task> listTasks(String instanceId, String ownerAppCode, int limit) {
        String iid = requireInstanceId(instanceId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (limit < 1 || limit > 200) throw new IllegalArgumentException("limit must be 1..200");
        return dsl.selectFrom(TASK)
                .where(OWNER_APP.eq(owner).and(INSTANCE_ID.eq(iid)))
                .orderBy(CREATED_AT.desc())
                .limit(limit)
                .fetch(this::mapTask);
    }

    private Instance updateRunningState(
            String instanceId,
            String ownerAppCode,
            long expectedRevision,
            String toStatus,
            String currentNodeId,
            String contextJson) {
        String iid = requireInstanceId(instanceId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String context = requireJson(contextJson, "contextJson");
        var update =
                dsl.update(INSTANCE)
                        .set(STATUS, toStatus)
                        .set(CONTEXT_JSON, JSONB.valueOf(context))
                        .setNull(LOCKED_UNTIL)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime());
        if (currentNodeId == null) update.setNull(CURRENT_NODE_ID);
        else update.set(CURRENT_NODE_ID, requireNodeId(currentNodeId));
        int updated =
                update.where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(INSTANCE_ID.eq(iid))
                                        .and(STATUS.eq(WorkflowCodes.INSTANCE_RUNNING))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Instance revision conflict");
        return findInstance(iid, owner).orElseThrow();
    }

    private Definition mapDefinition(Record row) {
        JSONB graph = row.get(GRAPH_JSON);
        Integer version = row.get(GRAPH_VERSION);
        return new Definition(
                row.get(DEFINITION_ID_COL),
                row.get(DISPLAY_NAME),
                row.get(OWNER_APP),
                row.get(STATUS),
                graph == null ? DEFAULT_GRAPH_JSON : graph.data(),
                version == null ? 1 : version,
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private Instance mapInstance(Record row) {
        JSONB input = row.get(INPUT_JSON);
        JSONB context = row.get(CONTEXT_JSON);
        JSONB graph = row.get(GRAPH_JSON);
        return new Instance(
                row.get(INSTANCE_ID),
                row.get(DEFINITION_ID_COL),
                row.get(OWNER_APP),
                row.get(BUSINESS_KEY),
                input == null ? "{}" : input.data(),
                row.get(STATUS),
                row.get(CURRENT_NODE_ID),
                context == null ? "{}" : context.data(),
                graph == null ? null : graph.data(),
                row.get(INSTANCE_GRAPH_VERSION),
                row.get(LOCKED_UNTIL),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private Task mapTask(Record row) {
        JSONB output = row.get(OUTPUT_JSON);
        return new Task(
                row.get(TASK_ID),
                row.get(INSTANCE_ID),
                row.get(OWNER_APP),
                row.get(NODE_ID),
                row.get(STATUS),
                row.get(ASSIGNEE_REF),
                output == null ? null : output.data(),
                row.get(CREATED_AT),
                row.get(COMPLETED_AT));
    }

    private String requireGraph(String graphJson) {
        String graph = graphJson == null || graphJson.isBlank() ? DEFAULT_GRAPH_JSON : graphJson;
        if (graph.length() > 1_048_576)
            throw new IllegalArgumentException("graphJson exceeds 1MiB");
        WorkflowGraph.parse(mapper, graph);
        return graph;
    }

    private static String requireId(String definitionId) {
        if (definitionId == null || !DEFINITION_ID.matcher(definitionId).matches())
            throw new IllegalArgumentException("Invalid definitionId");
        return definitionId;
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

    private static String requireInstanceId(String instanceId) {
        if (instanceId == null || instanceId.isBlank() || instanceId.length() > 64)
            throw new IllegalArgumentException("instanceId is required (max 64)");
        return instanceId.trim();
    }

    private static String requireNodeId(String nodeId) {
        if (nodeId == null || nodeId.isBlank() || nodeId.length() > 64)
            throw new IllegalArgumentException("nodeId is required (max 64)");
        return nodeId.trim();
    }

    private static String optionalBusinessKey(String businessKey) {
        if (businessKey == null || businessKey.isBlank()) return null;
        String value = businessKey.trim();
        if (value.length() > 200) throw new IllegalArgumentException("businessKey max 200");
        return value;
    }

    private static String requireJson(String json, String name) {
        if (json == null || json.isBlank()) return "{}";
        if (json.length() > 1_048_576) throw new IllegalArgumentException(name + " exceeds 1MiB");
        return json;
    }
}
