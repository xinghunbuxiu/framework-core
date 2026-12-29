package io.framework.organization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.organization.OrganizationDirectoryAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OrganizationDirectoryPluginProviderTest {
    private final OrganizationDirectoryPluginProvider provider =
            new OrganizationDirectoryPluginProvider();
    private final InMemoryDirectory store = new InMemoryDirectory();
    private final PluginContext context =
            new PluginContext() {
                @Override
                @SuppressWarnings("unchecked")
                public <T> T service(String serviceId, Class<T> serviceContract) {
                    if (OrganizationDirectoryPluginProvider.SERVICE_DIRECTORY.equals(serviceId))
                        return (T) store;
                    throw new IllegalStateException("unexpected service " + serviceId);
                }

                @Override
                public Map<String, String> configuration() {
                    return Map.of();
                }
            };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @BeforeEach
    void contribute() {
        provider.contribute(context);
    }

    @Test
    void contributesDirectoryNode() {
        Map<String, NodeContribution> byKey =
                provider.contribute(context).stream()
                        .collect(
                                Collectors.toMap(
                                        NodeContribution::contributionKey, Function.identity()));
        assertEquals(1, byKey.size());
        assertTrue(
                byKey.get(OrganizationDirectoryPluginProvider.DIRECTORY_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE));
        assertTrue(
                byKey.get(OrganizationDirectoryPluginProvider.DIRECTORY_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(OrganizationDirectoryPluginProvider.ACTION_MEMBER_BIND));
        assertTrue(
                byKey.get(OrganizationDirectoryPluginProvider.DIRECTORY_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(OrganizationDirectoryPluginProvider.ACTION_DATASCOPE_RESOLVE));
        assertTrue(
                byKey.get(OrganizationDirectoryPluginProvider.DIRECTORY_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(OrganizationDirectoryPluginProvider.ACTION_UNIT_BIND_NODE));
        assertTrue(
                byKey.get(OrganizationDirectoryPluginProvider.DIRECTORY_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(
                                OrganizationDirectoryPluginProvider
                                        .ACTION_UNIT_MATERIALIZE_PARENT));
    }

    @Test
    void createsMerchantThenStoreAndListsChildren() {
        var handlers = contribution().handlers();
        var merchant =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("unitId", "merchant.root")
                                        .put("unitKind", "MERCHANT")
                                        .put("displayName", "Root Merchant"),
                                auth);
        assertEquals("MERCHANT", merchant.path("unitKind").asText());

        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("unitId", "store.downtown")
                                .put("unitKind", "STORE")
                                .put("displayName", "Downtown")
                                .put("parentUnitId", "merchant.root"),
                        auth);

        var listed =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_LIST)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("parentUnitId", "merchant.root"),
                                auth);
        assertEquals(1, listed.path("items").size());
    }

    @Test
    void rejectsStoreUnderStore() {
        var handlers = contribution().handlers();
        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("unitId", "merchant.root")
                                .put("unitKind", "MERCHANT")
                                .put("displayName", "Root"),
                        auth);
        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("unitId", "store.a")
                                .put("unitKind", "STORE")
                                .put("displayName", "A")
                                .put("parentUnitId", "merchant.root"),
                        auth);
        assertThrows(
                RuntimeException.class,
                () ->
                        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                                .handle(
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("unitId", "store.b")
                                                .put("unitKind", "STORE")
                                                .put("displayName", "B")
                                                .put("parentUnitId", "store.a"),
                                        auth));
    }

    @Test
    void createsCentralWarehouseUnderMerchant() {
        var handlers = contribution().handlers();
        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("unitId", "merchant.root")
                                .put("unitKind", "MERCHANT")
                                .put("displayName", "Root"),
                        auth);
        var warehouse =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("unitId", "wh.central")
                                        .put("unitKind", "CENTRAL_WAREHOUSE")
                                        .put("displayName", "Central WH")
                                        .put("parentUnitId", "merchant.root"),
                                auth);
        assertEquals("CENTRAL_WAREHOUSE", warehouse.path("unitKind").asText());
    }

    @Test
    void bindsMemberSetsScopeAndResolves() {
        var handlers = contribution().handlers();
        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("unitId", "merchant.root")
                                .put("unitKind", "MERCHANT")
                                .put("displayName", "Root"),
                        auth);
        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("unitId", "store.a")
                                .put("unitKind", "STORE")
                                .put("displayName", "A")
                                .put("parentUnitId", "merchant.root"),
                        auth);

        var member =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_MEMBER_BIND)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("memberId", "mem.alice")
                                        .put("humanRef", "human-alice")
                                        .put("unitId", "store.a"),
                                auth);
        assertEquals("ACTIVE", member.path("status").asText());

        handlers.get(OrganizationDirectoryPluginProvider.ACTION_DATASCOPE_SET)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("scopeId", "scp.alice")
                                .put("memberId", "mem.alice")
                                .put("scopeKind", "SELF_UNIT"),
                        auth);

        var allowed =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_DATASCOPE_RESOLVE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("humanRef", "human-alice")
                                        .put("unitId", "store.a"),
                                auth);
        assertTrue(allowed.path("allowed").asBoolean());

        var denied =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_DATASCOPE_RESOLVE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("humanRef", "human-alice")
                                        .put("unitId", "merchant.root"),
                                auth);
        assertFalse(denied.path("allowed").asBoolean());

        var listed =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_DATASCOPE_LIST_ALLOWED)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("humanRef", "human-alice"),
                                auth);
        assertEquals(1, listed.path("unitIds").size());
        assertEquals("store.a", listed.path("unitIds").get(0).asText());
    }

    @Test
    void bindsAndClearsFrameworkNode() {
        var handlers = contribution().handlers();
        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("unitId", "merchant.root")
                                .put("unitKind", "MERCHANT")
                                .put("displayName", "Root"),
                        auth);
        var bound =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_BIND_NODE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("unitId", "merchant.root")
                                        .put(
                                                "frameworkNodeId",
                                                "11111111-1111-1111-1111-111111111111")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals(
                "11111111-1111-1111-1111-111111111111", bound.path("frameworkNodeId").asText());
        var cleared =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CLEAR_NODE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("unitId", "merchant.root")
                                        .put("expectedRevision", 2),
                                auth);
        assertTrue(
                cleared.path("frameworkNodeId").isNull()
                        || cleared.path("frameworkNodeId").asText().isBlank()
                        || cleared.path("frameworkNodeId").isMissingNode());
    }

    @Test
    void bindNodeAutoMaterializesParentContainsRelation() {
        var handlers = contribution().handlers();
        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("unitId", "merchant.root")
                                .put("unitKind", "MERCHANT")
                                .put("displayName", "Root"),
                        auth);
        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("unitId", "store.a")
                                .put("unitKind", "STORE")
                                .put("displayName", "A")
                                .put("parentUnitId", "merchant.root"),
                        auth);
        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_BIND_NODE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("unitId", "merchant.root")
                                .put("frameworkNodeId", "11111111-1111-1111-1111-111111111111")
                                .put("expectedRevision", 1),
                        auth);
        // ADR-0106: child bind with parent Node ready → auto-materialize
        var boundChild =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_BIND_NODE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("unitId", "store.a")
                                        .put(
                                                "frameworkNodeId",
                                                "22222222-2222-2222-2222-222222222222")
                                        .put("expectedRevision", 1),
                                auth);
        assertNotNull(boundChild.path("parentRelationId").asText(null));
        assertFalse(boundChild.path("parentRelationId").asText().isBlank());
        assertEquals(3, boundChild.path("revision").asLong());

        // Explicit Gate remains idempotent repair
        var rematerialized =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_MATERIALIZE_PARENT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("unitId", "store.a")
                                        .put("expectedRevision", 3),
                                auth);
        assertEquals(
                boundChild.path("parentRelationId").asText(),
                rematerialized.path("parentRelationId").asText());

        assertThrows(
                RuntimeException.class,
                () ->
                        handlers.get(
                                        OrganizationDirectoryPluginProvider
                                                .ACTION_UNIT_MATERIALIZE_PARENT)
                                .handle(
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("unitId", "merchant.root")
                                                .put("expectedRevision", 2),
                                        auth));
    }

    @Test
    void disablesLeafUnit() {
        var handlers = contribution().handlers();
        handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("unitId", "merchant.root")
                                .put("unitKind", "MERCHANT")
                                .put("displayName", "Root"),
                        auth);
        var disabled =
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_DISABLE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("unitId", "merchant.root")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertFalse(
                handlers.get(OrganizationDirectoryPluginProvider.ACTION_UNIT_GET)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("unitId", "merchant.root"),
                                auth)
                        .path("found")
                        .asBoolean());
    }

    private NodeContribution contribution() {
        return provider.contribute(context).stream()
                .filter(
                        c ->
                                OrganizationDirectoryPluginProvider.DIRECTORY_CONTRIBUTION_KEY
                                        .equals(c.contributionKey()))
                .findFirst()
                .orElseThrow();
    }

    private static final class InMemoryDirectory implements OrganizationDirectoryAccess {
        private final ConcurrentHashMap<String, Unit> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Member> members = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, DataScope> scopes = new ConcurrentHashMap<>();

        @Override
        public Unit create(
                String unitId, String unitKind, String displayName, String parentUnitId) {
            if (parentUnitId == null || parentUnitId.isBlank()) {
                if (!"MERCHANT".equals(unitKind))
                    throw new IllegalArgumentException("Root unitKind must be MERCHANT");
            } else {
                Unit parent = rows.get(parentUnitId);
                if (parent == null || !"ACTIVE".equals(parent.status()))
                    throw new IllegalArgumentException("parentUnitId not found or inactive");
                if ("STORE".equals(parent.unitKind()) && "STORE".equals(unitKind))
                    throw new IllegalArgumentException("STORE cannot host STORE");
            }
            Unit unit =
                    new Unit(
                            unitId,
                            unitKind,
                            displayName,
                            parentUnitId == null || parentUnitId.isBlank() ? null : parentUnitId,
                            null,
                            null,
                            "ACTIVE",
                            1L,
                            OffsetDateTime.now(),
                            OffsetDateTime.now());
            rows.put(unitId, unit);
            return unit;
        }

        @Override
        public Unit update(String unitId, String displayName, long expectedRevision) {
            Unit current = rows.get(unitId);
            Unit next =
                    new Unit(
                            unitId,
                            current.unitKind(),
                            displayName,
                            current.parentUnitId(),
                            current.frameworkNodeId(),
                            current.parentRelationId(),
                            "ACTIVE",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            rows.put(unitId, next);
            return next;
        }

        @Override
        public Unit disable(String unitId, long expectedRevision) {
            Unit current = rows.get(unitId);
            Unit next =
                    new Unit(
                            current.unitId(),
                            current.unitKind(),
                            current.displayName(),
                            current.parentUnitId(),
                            current.frameworkNodeId(),
                            null,
                            "DISABLED",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            rows.put(unitId, next);
            return next;
        }

        @Override
        public Unit bindFrameworkNode(
                String unitId, String frameworkNodeId, long expectedRevision) {
            Unit current = rows.get(unitId);
            Unit next =
                    new Unit(
                            current.unitId(),
                            current.unitKind(),
                            current.displayName(),
                            current.parentUnitId(),
                            frameworkNodeId,
                            current.parentRelationId(),
                            "ACTIVE",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            rows.put(unitId, next);
            Unit result = next;
            if (next.parentUnitId() != null && !next.parentUnitId().isBlank()) {
                Unit parent = rows.get(next.parentUnitId());
                if (parent != null
                        && parent.frameworkNodeId() != null
                        && !parent.frameworkNodeId().isBlank())
                    result = materializeParentRelation(unitId, next.revision());
            }
            if (frameworkNodeId != null && !frameworkNodeId.isBlank()) {
                for (Unit child : listActive(unitId, null)) {
                    if (child.frameworkNodeId() == null || child.frameworkNodeId().isBlank())
                        continue;
                    materializeParentRelation(child.unitId(), child.revision());
                }
            }
            return rows.getOrDefault(result.unitId(), result);
        }

        @Override
        public Unit clearFrameworkNode(String unitId, long expectedRevision) {
            Unit current = rows.get(unitId);
            Unit next =
                    new Unit(
                            current.unitId(),
                            current.unitKind(),
                            current.displayName(),
                            current.parentUnitId(),
                            null,
                            null,
                            "ACTIVE",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            rows.put(unitId, next);
            return next;
        }

        @Override
        public Unit materializeParentRelation(String unitId, long expectedRevision) {
            Unit current = rows.get(unitId);
            if (current == null
                    || current.revision() != expectedRevision
                    || !"ACTIVE".equals(current.status()))
                throw new IllegalStateException("Unit revision conflict");
            if (current.parentUnitId() == null || current.parentUnitId().isBlank())
                throw new IllegalArgumentException("root units have no parent edge");
            Unit parent = rows.get(current.parentUnitId());
            if (parent == null || !"ACTIVE".equals(parent.status()))
                throw new IllegalArgumentException("parentUnitId not found or inactive");
            if (parent.frameworkNodeId() == null
                    || parent.frameworkNodeId().isBlank()
                    || current.frameworkNodeId() == null
                    || current.frameworkNodeId().isBlank())
                throw new IllegalArgumentException("parent and child frameworkNodeId are required");
            String relationId =
                    current.parentRelationId() == null
                            ? "rel_" + UUID.randomUUID()
                            : current.parentRelationId();
            Unit next =
                    new Unit(
                            current.unitId(),
                            current.unitKind(),
                            current.displayName(),
                            current.parentUnitId(),
                            current.frameworkNodeId(),
                            relationId,
                            "ACTIVE",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            rows.put(unitId, next);
            return next;
        }

        @Override
        public List<Unit> listActive(String parentUnitId, String unitKind) {
            String parent = parentUnitId == null || parentUnitId.isBlank() ? null : parentUnitId;
            List<Unit> result = new ArrayList<>();
            for (Unit unit : rows.values()) {
                if (!"ACTIVE".equals(unit.status())) continue;
                boolean parentMatch =
                        parent == null
                                ? unit.parentUnitId() == null
                                : parent.equals(unit.parentUnitId());
                if (!parentMatch) continue;
                if (unitKind != null && !unitKind.isBlank() && !unitKind.equals(unit.unitKind()))
                    continue;
                result.add(unit);
            }
            return result;
        }

        @Override
        public Optional<Unit> findActive(String unitId) {
            Unit unit = rows.get(unitId);
            if (unit == null || !"ACTIVE".equals(unit.status())) return Optional.empty();
            return Optional.of(unit);
        }

        @Override
        public Optional<Unit> findAny(String unitId) {
            return Optional.ofNullable(rows.get(unitId));
        }

        @Override
        public Member bindMember(String memberId, String humanRef, String unitId) {
            if (findActive(unitId).isEmpty())
                throw new IllegalArgumentException("unitId not found or inactive");
            Member member =
                    new Member(
                            memberId,
                            humanRef,
                            unitId,
                            "ACTIVE",
                            1L,
                            OffsetDateTime.now(),
                            OffsetDateTime.now());
            members.put(memberId, member);
            return member;
        }

        @Override
        public Member disableMember(String memberId, long expectedRevision) {
            Member current = members.get(memberId);
            Member next =
                    new Member(
                            current.memberId(),
                            current.humanRef(),
                            current.unitId(),
                            "DISABLED",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            members.put(memberId, next);
            scopes.values()
                    .removeIf(
                            scope ->
                                    scope.memberId().equals(memberId)
                                            && "ACTIVE".equals(scope.status()));
            return next;
        }

        @Override
        public Optional<Member> findMember(String memberId) {
            return Optional.ofNullable(members.get(memberId));
        }

        @Override
        public List<Member> listMembers(String humanRefOrNull, String unitIdOrNull) {
            return members.values().stream()
                    .filter(
                            m ->
                                    humanRefOrNull == null
                                            || humanRefOrNull.isBlank()
                                            || m.humanRef().equals(humanRefOrNull))
                    .filter(
                            m ->
                                    unitIdOrNull == null
                                            || unitIdOrNull.isBlank()
                                            || m.unitId().equals(unitIdOrNull))
                    .toList();
        }

        @Override
        public DataScope setDataScope(
                String scopeId, String memberId, String scopeKind, String unitIdsJson) {
            Member member = members.get(memberId);
            if (member == null || !"ACTIVE".equals(member.status()))
                throw new IllegalArgumentException("member not active");
            scopes.values()
                    .removeIf(s -> s.memberId().equals(memberId) && "ACTIVE".equals(s.status()));
            DataScope scope =
                    new DataScope(
                            scopeId,
                            memberId,
                            scopeKind,
                            unitIdsJson == null ? "[]" : unitIdsJson,
                            "ACTIVE",
                            1L,
                            OffsetDateTime.now(),
                            OffsetDateTime.now());
            scopes.put(scopeId, scope);
            return scope;
        }

        @Override
        public Optional<DataScope> findActiveDataScope(String memberId) {
            return scopes.values().stream()
                    .filter(s -> s.memberId().equals(memberId) && "ACTIVE".equals(s.status()))
                    .findFirst();
        }

        @Override
        public boolean resolveAllowed(String humanRef, String unitId) {
            for (Member membership : members.values()) {
                if (!"ACTIVE".equals(membership.status())
                        || !membership.humanRef().equals(humanRef)) continue;
                Optional<DataScope> scope = findActiveDataScope(membership.memberId());
                if (scope.isEmpty()) continue;
                if ("SELF_UNIT".equals(scope.get().scopeKind())
                        && membership.unitId().equals(unitId)) return true;
                if ("UNIT_SUBTREE".equals(scope.get().scopeKind())) {
                    if (membership.unitId().equals(unitId)) return true;
                    Optional<Unit> candidate = findAny(unitId);
                    while (candidate.isPresent() && candidate.get().parentUnitId() != null) {
                        if (membership.unitId().equals(candidate.get().parentUnitId())) return true;
                        candidate = findAny(candidate.get().parentUnitId());
                    }
                }
                if ("UNIT_LIST".equals(scope.get().scopeKind())
                        && scope.get().unitIdsJson() != null
                        && scope.get().unitIdsJson().contains("\"" + unitId + "\"")) return true;
            }
            return false;
        }

        @Override
        public List<String> listAllowedUnits(String humanRef) {
            List<String> ids = new ArrayList<>();
            for (Member membership : members.values()) {
                if (!"ACTIVE".equals(membership.status())
                        || !membership.humanRef().equals(humanRef)) continue;
                Optional<DataScope> scope = findActiveDataScope(membership.memberId());
                if (scope.isEmpty()) continue;
                if ("SELF_UNIT".equals(scope.get().scopeKind())) {
                    if (findActive(membership.unitId()).isPresent()
                            && !ids.contains(membership.unitId())) ids.add(membership.unitId());
                } else if ("UNIT_LIST".equals(scope.get().scopeKind())
                        && scope.get().unitIdsJson() != null) {
                    for (Unit unit : rows.values()) {
                        if ("ACTIVE".equals(unit.status())
                                && scope.get().unitIdsJson().contains("\"" + unit.unitId() + "\"")
                                && !ids.contains(unit.unitId())) ids.add(unit.unitId());
                    }
                } else if ("UNIT_SUBTREE".equals(scope.get().scopeKind())) {
                    collectSubtree(membership.unitId(), ids);
                }
            }
            return ids;
        }

        private void collectSubtree(String root, List<String> ids) {
            if (!findActive(root).isPresent()) return;
            if (!ids.contains(root)) ids.add(root);
            for (Unit unit : rows.values()) {
                if ("ACTIVE".equals(unit.status()) && root.equals(unit.parentUnitId()))
                    collectSubtree(unit.unitId(), ids);
            }
        }
    }
}
