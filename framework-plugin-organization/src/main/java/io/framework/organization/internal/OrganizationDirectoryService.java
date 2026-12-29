package io.framework.organization.internal;

import static org.jooq.impl.DSL.currentOffsetDateTime;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.ManagedNodeRelations;
import io.framework.api.organization.OrganizationDirectoryAccess;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.Condition;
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

/**
 * 组织目录 Host 薄存储（ADR-0032/0044/0045/0074/0150）。
 *
 * <p>PLATFORM_SHARED：机构 spine，全局 PK，不改为 APP_OWNED（ADR-0109/0168）。
 */
@Service
public class OrganizationDirectoryService implements OrganizationDirectoryAccess {
    private static final Pattern UNIT_ID =
            Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Table<?> UNIT = DSL.table(DSL.name("fw_plugin_organization_unit"));
    private static final Field<String> UNIT_ID_COL = DSL.field(DSL.name("unit_id"), String.class);
    private static final Field<String> UNIT_KIND = DSL.field(DSL.name("unit_kind"), String.class);
    private static final Field<String> DISPLAY_NAME =
            DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> PARENT_UNIT_ID =
            DSL.field(DSL.name("parent_unit_id"), String.class);
    private static final Field<String> FRAMEWORK_NODE_ID =
            DSL.field(DSL.name("framework_node_id"), String.class);
    private static final Field<UUID> PARENT_RELATION_ID =
            DSL.field(DSL.name("parent_relation_id"), UUID.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> MEMBER = DSL.table(DSL.name("fw_plugin_organization_member"));
    private static final Field<String> MEMBER_ID = DSL.field(DSL.name("member_id"), String.class);
    private static final Field<String> HUMAN_REF = DSL.field(DSL.name("human_ref"), String.class);

    private static final Table<?> SCOPE = DSL.table(DSL.name("fw_plugin_organization_data_scope"));
    private static final Field<String> SCOPE_ID = DSL.field(DSL.name("scope_id"), String.class);
    private static final Field<String> SCOPE_KIND = DSL.field(DSL.name("scope_kind"), String.class);
    private static final Field<JSONB> UNIT_IDS_JSON =
            DSL.field(DSL.name("unit_ids_json"), JSONB.class);

    private final DSLContext dsl;
    private final ManagedNodeRelations nodeRelations;
    private final ObjectMapper objectMapper;

    public OrganizationDirectoryService(
            DSLContext dsl, ManagedNodeRelations nodeRelations, ObjectMapper objectMapper) {
        this.dsl = dsl;
        this.nodeRelations = nodeRelations;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public Unit create(String unitId, String unitKind, String displayName, String parentUnitId) {
        String id = requireUnitId(unitId);
        String kind = OrganizationCodes.requireKind(unitKind);
        String name = requireDisplayName(displayName);
        String parentId = normalizeParent(parentUnitId);
        if (parentId != null && findActive(parentId).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "parentUnitId not found or inactive");
        if (dsl.fetchExists(dsl.selectOne().from(UNIT).where(UNIT_ID_COL.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unit already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(UNIT)
                .set(UNIT_ID_COL, id)
                .set(UNIT_KIND, kind)
                .set(DISPLAY_NAME, name)
                .set(PARENT_UNIT_ID, parentId)
                .setNull(FRAMEWORK_NODE_ID)
                .set(STATUS, OrganizationCodes.STATUS_ACTIVE)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return findActive(id).orElseThrow();
    }

    @Override
    @Transactional
    public Unit update(String unitId, String displayName, long expectedRevision) {
        String id = requireUnitId(unitId);
        String name = requireDisplayName(displayName);
        requireActiveUnitForUpdate(id, expectedRevision);
        int updated =
                dsl.update(UNIT)
                        .set(DISPLAY_NAME, name)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                UNIT_ID_COL
                                        .eq(id)
                                        .and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unit revision conflict");
        return findActive(id).orElseThrow();
    }

    @Override
    @Transactional
    public Unit disable(String unitId, long expectedRevision) {
        String id = requireUnitId(unitId);
        Record row = requireActiveUnitRowForUpdate(id, expectedRevision);
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(UNIT)
                        .where(
                                PARENT_UNIT_ID
                                        .eq(id)
                                        .and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE)))))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Unit has active children; disable children first");
        revokeParentRelationMirror(row.get(PARENT_RELATION_ID));
        int updated =
                dsl.update(UNIT)
                        .set(STATUS, OrganizationCodes.STATUS_DISABLED)
                        .setNull(PARENT_RELATION_ID)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                UNIT_ID_COL
                                        .eq(id)
                                        .and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unit revision conflict");
        return findAny(id).orElseThrow();
    }

    @Override
    @Transactional
    public Unit bindFrameworkNode(String unitId, String frameworkNodeId, long expectedRevision) {
        String id = requireUnitId(unitId);
        String nodeId = requireFrameworkNodeId(frameworkNodeId);
        requireActiveUnitForUpdate(id, expectedRevision);
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(UNIT)
                        .where(FRAMEWORK_NODE_ID.eq(nodeId).and(UNIT_ID_COL.ne(id)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "frameworkNodeId already bound");
        int updated =
                dsl.update(UNIT)
                        .set(FRAMEWORK_NODE_ID, nodeId)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                UNIT_ID_COL
                                        .eq(id)
                                        .and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unit revision conflict");
        Unit bound = findActive(id).orElseThrow();
        return autoMaterializeAfterBind(bound);
    }

    @Override
    @Transactional
    public Unit clearFrameworkNode(String unitId, long expectedRevision) {
        String id = requireUnitId(unitId);
        Record row = requireActiveUnitRowForUpdate(id, expectedRevision);
        revokeParentRelationMirror(row.get(PARENT_RELATION_ID));
        int updated =
                dsl.update(UNIT)
                        .setNull(FRAMEWORK_NODE_ID)
                        .setNull(PARENT_RELATION_ID)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                UNIT_ID_COL
                                        .eq(id)
                                        .and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unit revision conflict");
        return findActive(id).orElseThrow();
    }

    @Override
    @Transactional
    public Unit materializeParentRelation(String unitId, long expectedRevision) {
        String id = requireUnitId(unitId);
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record row = dsl.selectFrom(UNIT).where(UNIT_ID_COL.eq(id)).forUpdate().fetchOne();
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unit not found");
        if (!OrganizationCodes.STATUS_ACTIVE.equals(row.get(STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unit is not active");
        Long currentRevision = row.get(REVISION);
        if (currentRevision == null || currentRevision != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unit revision conflict");
        String parentId = row.get(PARENT_UNIT_ID);
        if (parentId == null || parentId.isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "root units have no parent edge");
        String childNodeText = row.get(FRAMEWORK_NODE_ID);
        if (childNodeText == null || childNodeText.isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "child frameworkNodeId is required");
        Unit parent =
                findActive(parentId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.BAD_REQUEST,
                                                "parentUnitId not found or inactive"));
        if (parent.frameworkNodeId() == null || parent.frameworkNodeId().isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "parent frameworkNodeId is required");

        UUID sourceNodeId = parseUuid(parent.frameworkNodeId(), "parent frameworkNodeId");
        UUID targetNodeId = parseUuid(childNodeText, "child frameworkNodeId");
        UUID existingRelationId = row.get(PARENT_RELATION_ID);
        if (existingRelationId != null) {
            try {
                ManagedNodeRelations.RelationView existing = nodeRelations.get(existingRelationId);
                if (OrganizationCodes.STATUS_ACTIVE.equals(existing.status())
                        && sourceNodeId.equals(existing.sourceNodeId())
                        && targetNodeId.equals(existing.targetNodeId())
                        && OrganizationCodes.RELATION_CONTAINS.equals(existing.relationType())) {
                    return toUnit(row);
                }
            } catch (ResponseStatusException ignored) {
                // recreate when prior mirror is missing or incompatible
            }
        }

        ManagedNodeRelations.RelationView created =
                nodeRelations.materializePlatformOnly(
                        new ManagedNodeRelations.CreateRequest(
                                sourceNodeId,
                                OrganizationCodes.RELATION_CONTAINS,
                                targetNodeId,
                                nodeRelations.platformNodeId(),
                                null,
                                null,
                                objectMapper.createObjectNode()));

        int updated =
                dsl.update(UNIT)
                        .set(PARENT_RELATION_ID, created.id())
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                UNIT_ID_COL
                                        .eq(id)
                                        .and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unit revision conflict");
        return findActive(id).orElseThrow();
    }

    /** ADR-0106: when both parent and child Framework Nodes exist, mirror CONTAINS. */
    private Unit autoMaterializeAfterBind(Unit bound) {
        Unit result = bound;
        if (isReadyForParentMaterialize(bound))
            result = materializeParentRelation(bound.unitId(), bound.revision());
        if (bound.frameworkNodeId() == null || bound.frameworkNodeId().isBlank()) return result;
        for (Unit child : listActive(bound.unitId(), null)) {
            if (child.frameworkNodeId() == null || child.frameworkNodeId().isBlank()) continue;
            materializeParentRelation(child.unitId(), child.revision());
        }
        return findActive(result.unitId()).orElse(result);
    }

    private boolean isReadyForParentMaterialize(Unit unit) {
        if (unit.parentUnitId() == null || unit.parentUnitId().isBlank()) return false;
        if (unit.frameworkNodeId() == null || unit.frameworkNodeId().isBlank()) return false;
        return findActive(unit.parentUnitId())
                .map(
                        parent ->
                                parent.frameworkNodeId() != null
                                        && !parent.frameworkNodeId().isBlank())
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Unit> listActive(String parentUnitId, String unitKind) {
        Condition condition = STATUS.eq(OrganizationCodes.STATUS_ACTIVE);
        if (parentUnitId == null || parentUnitId.isBlank())
            condition = condition.and(PARENT_UNIT_ID.isNull());
        else condition = condition.and(PARENT_UNIT_ID.eq(requireUnitId(parentUnitId)));
        if (unitKind != null && !unitKind.isBlank())
            condition = condition.and(UNIT_KIND.eq(OrganizationCodes.requireKind(unitKind)));
        return dsl.selectFrom(UNIT).where(condition).orderBy(UNIT_ID_COL.asc()).fetch(this::toUnit);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Unit> findActive(String unitId) {
        String id = requireUnitId(unitId);
        Record row =
                dsl.selectFrom(UNIT)
                        .where(UNIT_ID_COL.eq(id).and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE)))
                        .fetchOne();
        return Optional.ofNullable(row).map(this::toUnit);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Unit> findAny(String unitId) {
        String id = requireUnitId(unitId);
        Record row = dsl.selectFrom(UNIT).where(UNIT_ID_COL.eq(id)).fetchOne();
        return Optional.ofNullable(row).map(this::toUnit);
    }

    @Override
    @Transactional
    public Member bindMember(String memberId, String humanRef, String unitId) {
        String id = requireMemberId(memberId);
        String human = requireHumanRef(humanRef);
        String unit = requireUnitId(unitId);
        if (findActive(unit).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "unitId not found or inactive");
        if (dsl.fetchExists(dsl.selectOne().from(MEMBER).where(MEMBER_ID.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Member already exists");
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(MEMBER)
                        .where(
                                HUMAN_REF
                                        .eq(human)
                                        .and(UNIT_ID_COL.eq(unit))
                                        .and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE)))))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Active membership already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(MEMBER)
                .set(MEMBER_ID, id)
                .set(HUMAN_REF, human)
                .set(UNIT_ID_COL, unit)
                .set(STATUS, OrganizationCodes.STATUS_ACTIVE)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return findMember(id).orElseThrow();
    }

    @Override
    @Transactional
    public Member disableMember(String memberId, long expectedRevision) {
        String id = requireMemberId(memberId);
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        int updated =
                dsl.update(MEMBER)
                        .set(STATUS, OrganizationCodes.STATUS_DISABLED)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                MEMBER_ID
                                        .eq(id)
                                        .and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Member revision conflict");
        dsl.update(SCOPE)
                .set(STATUS, OrganizationCodes.STATUS_DISABLED)
                .set(UPDATED_AT, currentOffsetDateTime())
                .where(MEMBER_ID.eq(id).and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE)))
                .execute();
        return findMember(id).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Member> findMember(String memberId) {
        String id = requireMemberId(memberId);
        Record row = dsl.selectFrom(MEMBER).where(MEMBER_ID.eq(id)).fetchOne();
        return Optional.ofNullable(row).map(this::toMember);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Member> listMembers(String humanRefOrNull, String unitIdOrNull) {
        Condition condition = DSL.trueCondition();
        if (humanRefOrNull != null && !humanRefOrNull.isBlank())
            condition = condition.and(HUMAN_REF.eq(requireHumanRef(humanRefOrNull)));
        if (unitIdOrNull != null && !unitIdOrNull.isBlank())
            condition = condition.and(UNIT_ID_COL.eq(requireUnitId(unitIdOrNull)));
        return dsl.selectFrom(MEMBER)
                .where(condition)
                .orderBy(CREATED_AT.asc())
                .fetch(this::toMember);
    }

    @Override
    @Transactional
    public DataScope setDataScope(
            String scopeId, String memberId, String scopeKind, String unitIdsJson) {
        String id = requireScopeId(scopeId);
        String mid = requireMemberId(memberId);
        String kind = OrganizationCodes.requireScopeKind(scopeKind);
        Member member =
                findMember(mid)
                        .filter(m -> OrganizationCodes.STATUS_ACTIVE.equals(m.status()))
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.BAD_REQUEST, "member not active"));
        String normalizedJson = normalizeUnitIdsJson(kind, unitIdsJson, member.unitId());
        dsl.update(SCOPE)
                .set(STATUS, OrganizationCodes.STATUS_DISABLED)
                .set(UPDATED_AT, currentOffsetDateTime())
                .where(MEMBER_ID.eq(mid).and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE)))
                .execute();
        if (dsl.fetchExists(dsl.selectOne().from(SCOPE).where(SCOPE_ID.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "scopeId already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(SCOPE)
                .set(SCOPE_ID, id)
                .set(MEMBER_ID, mid)
                .set(SCOPE_KIND, kind)
                .set(UNIT_IDS_JSON, JSONB.valueOf(normalizedJson))
                .set(STATUS, OrganizationCodes.STATUS_ACTIVE)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return findActiveDataScope(mid).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DataScope> findActiveDataScope(String memberId) {
        String mid = requireMemberId(memberId);
        Record row =
                dsl.selectFrom(SCOPE)
                        .where(MEMBER_ID.eq(mid).and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE)))
                        .fetchOne();
        return Optional.ofNullable(row).map(this::toScope);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean resolveAllowed(String humanRef, String unitId) {
        String human = requireHumanRef(humanRef);
        String unit = requireUnitId(unitId);
        List<Member> memberships =
                dsl.selectFrom(MEMBER)
                        .where(HUMAN_REF.eq(human).and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE)))
                        .fetch(this::toMember);
        if (memberships.isEmpty()) return false;
        for (Member membership : memberships) {
            Optional<DataScope> scope = findActiveDataScope(membership.memberId());
            if (scope.isEmpty()) continue;
            if (allows(scope.get(), membership, unit)) return true;
        }
        return false;
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> listAllowedUnits(String humanRef) {
        String human = requireHumanRef(humanRef);
        List<Member> memberships =
                dsl.selectFrom(MEMBER)
                        .where(HUMAN_REF.eq(human).and(STATUS.eq(OrganizationCodes.STATUS_ACTIVE)))
                        .fetch(this::toMember);
        if (memberships.isEmpty()) return List.of();
        LinkedHashSet<String> allowed = new LinkedHashSet<>();
        for (Member membership : memberships) {
            Optional<DataScope> scope = findActiveDataScope(membership.memberId());
            if (scope.isEmpty()) continue;
            allowed.addAll(expandScopeUnits(scope.get(), membership));
        }
        return List.copyOf(allowed);
    }

    private List<String> expandScopeUnits(DataScope scope, Member membership) {
        return switch (scope.scopeKind()) {
            case OrganizationCodes.SCOPE_SELF_UNIT ->
                    findActive(membership.unitId())
                            .map(unit -> List.of(unit.unitId()))
                            .orElse(List.of());
            case OrganizationCodes.SCOPE_UNIT_LIST -> {
                List<String> ids = new ArrayList<>();
                for (String id : parseUnitIds(scope.unitIdsJson())) {
                    if (findActive(id).isPresent()) ids.add(id);
                }
                yield ids;
            }
            case OrganizationCodes.SCOPE_UNIT_SUBTREE -> {
                if (findActive(membership.unitId()).isEmpty()) yield List.of();
                List<String> ids = new ArrayList<>();
                collectSubtree(membership.unitId(), ids, new HashSet<>());
                yield ids;
            }
            default -> List.of();
        };
    }

    private void collectSubtree(String rootUnitId, List<String> out, Set<String> seen) {
        if (!seen.add(rootUnitId)) return;
        out.add(rootUnitId);
        for (Unit child : listActive(rootUnitId, null)) collectSubtree(child.unitId(), out, seen);
    }

    private boolean allows(DataScope scope, Member membership, String unitId) {
        return switch (scope.scopeKind()) {
            case OrganizationCodes.SCOPE_SELF_UNIT -> membership.unitId().equals(unitId);
            case OrganizationCodes.SCOPE_UNIT_SUBTREE ->
                    isSelfOrDescendant(membership.unitId(), unitId);
            case OrganizationCodes.SCOPE_UNIT_LIST ->
                    parseUnitIds(scope.unitIdsJson()).contains(unitId);
            default -> false;
        };
    }

    private boolean isSelfOrDescendant(String ancestorUnitId, String candidateUnitId) {
        if (ancestorUnitId.equals(candidateUnitId)) return true;
        String current = candidateUnitId;
        Set<String> seen = new HashSet<>();
        while (current != null && seen.add(current)) {
            Optional<Unit> row = findAny(current);
            if (row.isEmpty()) return false;
            String parent = row.get().parentUnitId();
            if (ancestorUnitId.equals(parent)) return true;
            current = parent;
        }
        return false;
    }

    private void requireActiveUnitForUpdate(String id, long expectedRevision) {
        requireActiveUnitRowForUpdate(id, expectedRevision);
    }

    private Unit toUnit(Record row) {
        UUID relationId = row.get(PARENT_RELATION_ID);
        return new Unit(
                row.get(UNIT_ID_COL),
                row.get(UNIT_KIND),
                row.get(DISPLAY_NAME),
                row.get(PARENT_UNIT_ID),
                row.get(FRAMEWORK_NODE_ID),
                relationId == null ? null : relationId.toString(),
                row.get(STATUS),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private Record requireActiveUnitRowForUpdate(String id, long expectedRevision) {
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record row = dsl.selectFrom(UNIT).where(UNIT_ID_COL.eq(id)).forUpdate().fetchOne();
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unit not found");
        if (!OrganizationCodes.STATUS_ACTIVE.equals(row.get(STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unit is not active");
        Long currentRevision = row.get(REVISION);
        if (currentRevision == null || currentRevision != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unit revision conflict");
        return row;
    }

    private void revokeParentRelationMirror(UUID relationId) {
        nodeRelations.revokePlatformManagedIfPresent(relationId);
    }

    private static UUID parseUuid(String value, String field) {
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " must be a UUID");
        }
    }

    private Member toMember(Record row) {
        return new Member(
                row.get(MEMBER_ID),
                row.get(HUMAN_REF),
                row.get(UNIT_ID_COL),
                row.get(STATUS),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private DataScope toScope(Record row) {
        JSONB json = row.get(UNIT_IDS_JSON);
        return new DataScope(
                row.get(SCOPE_ID),
                row.get(MEMBER_ID),
                row.get(SCOPE_KIND),
                json == null ? "[]" : json.data(),
                row.get(STATUS),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private static String requireUnitId(String unitId) {
        if (unitId == null || unitId.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unitId is required");
        String id = unitId.trim();
        if (!UNIT_ID.matcher(id).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unitId is invalid");
        return id;
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "displayName is required");
        String name = displayName.trim();
        if (name.length() > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "displayName is too long");
        return name;
    }

    private static String normalizeParent(String parentUnitId) {
        if (parentUnitId == null || parentUnitId.isBlank()) return null;
        return requireUnitId(parentUnitId);
    }

    private static String requireFrameworkNodeId(String frameworkNodeId) {
        if (frameworkNodeId == null || frameworkNodeId.isBlank() || frameworkNodeId.length() > 64)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "frameworkNodeId is required (max 64)");
        return frameworkNodeId.trim();
    }

    private static String requireMemberId(String memberId) {
        if (memberId == null || memberId.isBlank() || memberId.length() > 128)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "memberId is required (max 128)");
        return memberId.trim();
    }

    private static String requireHumanRef(String humanRef) {
        if (humanRef == null || humanRef.isBlank() || humanRef.length() > 200)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "humanRef is required (max 200)");
        return humanRef.trim();
    }

    private static String requireScopeId(String scopeId) {
        if (scopeId == null || scopeId.isBlank() || scopeId.length() > 128)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "scopeId is required (max 128)");
        return scopeId.trim();
    }

    private static String normalizeUnitIdsJson(
            String scopeKind, String unitIdsJson, String homeUnitId) {
        if (OrganizationCodes.SCOPE_UNIT_LIST.equals(scopeKind)) {
            List<String> ids =
                    parseUnitIds(unitIdsJson == null || unitIdsJson.isBlank() ? "[]" : unitIdsJson);
            if (ids.isEmpty())
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "UNIT_LIST requires unit ids");
            for (String id : ids) requireUnitId(id);
            try {
                return JSON.writeValueAsString(ids);
            } catch (Exception exception) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "unitIdsJson invalid", exception);
            }
        }
        try {
            return JSON.writeValueAsString(List.of(homeUnitId));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static List<String> parseUnitIds(String unitIdsJson) {
        try {
            List<String> ids =
                    JSON.readValue(
                            unitIdsJson == null || unitIdsJson.isBlank() ? "[]" : unitIdsJson,
                            new TypeReference<List<String>>() {});
            return ids == null ? List.of() : new ArrayList<>(ids);
        } catch (Exception exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "unitIdsJson invalid", exception);
        }
    }
}
