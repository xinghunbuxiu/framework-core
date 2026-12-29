package io.framework.organization;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.organization.OrganizationDirectoryAccess;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 组织目录：单元 / 成员 / DataScope / Node 绑定 / 父边物化（ADR-0032/0044/0045/0074/0150）。 */
public final class OrganizationDirectoryPluginProvider implements FrameworkPluginProvider {
    @Override
    public java.util.Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of(
                io.framework.organization.internal.OrganizationPluginRuntimeConfiguration.class);
    }

    public static final String PLUGIN_ID = "io.framework.organization";

    public static final String DIRECTORY_CONTRIBUTION_KEY = "directory";
    public static final String DIRECTORY_NODE_TYPE = "APP.io.framework.organization/DIRECTORY";

    public static final String ACTION_UNIT_LIST = "organization.unit.list";
    public static final String ACTION_UNIT_GET = "organization.unit.get";
    public static final String ACTION_UNIT_CREATE = "organization.unit.create";
    public static final String ACTION_UNIT_UPDATE = "organization.unit.update";
    public static final String ACTION_UNIT_DISABLE = "organization.unit.disable";
    public static final String ACTION_UNIT_BIND_NODE = "organization.unit.bind-node";
    public static final String ACTION_UNIT_CLEAR_NODE = "organization.unit.clear-node";
    public static final String ACTION_UNIT_MATERIALIZE_PARENT =
            "organization.unit.materialize-parent-relation";
    public static final String ACTION_MEMBER_BIND = "organization.member.bind";
    public static final String ACTION_MEMBER_GET = "organization.member.get";
    public static final String ACTION_MEMBER_LIST = "organization.member.list";
    public static final String ACTION_MEMBER_DISABLE = "organization.member.disable";
    public static final String ACTION_DATASCOPE_SET = "organization.datascope.set";
    public static final String ACTION_DATASCOPE_GET = "organization.datascope.get";
    public static final String ACTION_DATASCOPE_RESOLVE = "organization.datascope.resolve";
    public static final String ACTION_DATASCOPE_LIST_ALLOWED =
            "organization.datascope.list-allowed-units";

    public static final String SERVICE_DIRECTORY = "framework.organization.directory";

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
                        DIRECTORY_CONTRIBUTION_KEY,
                        Map.ofEntries(
                                Map.entry(ACTION_UNIT_LIST, this::listUnits),
                                Map.entry(ACTION_UNIT_GET, this::getUnit),
                                Map.entry(ACTION_UNIT_CREATE, this::createUnit),
                                Map.entry(ACTION_UNIT_UPDATE, this::updateUnit),
                                Map.entry(ACTION_UNIT_DISABLE, this::disableUnit),
                                Map.entry(ACTION_UNIT_BIND_NODE, this::bindNode),
                                Map.entry(ACTION_UNIT_CLEAR_NODE, this::clearNode),
                                Map.entry(
                                        ACTION_UNIT_MATERIALIZE_PARENT,
                                        this::materializeParentRelation),
                                Map.entry(ACTION_MEMBER_BIND, this::bindMember),
                                Map.entry(ACTION_MEMBER_GET, this::getMember),
                                Map.entry(ACTION_MEMBER_LIST, this::listMembers),
                                Map.entry(ACTION_MEMBER_DISABLE, this::disableMember),
                                Map.entry(ACTION_DATASCOPE_SET, this::setDataScope),
                                Map.entry(ACTION_DATASCOPE_GET, this::getDataScope),
                                Map.entry(ACTION_DATASCOPE_RESOLVE, this::resolveDataScope),
                                Map.entry(ACTION_DATASCOPE_LIST_ALLOWED, this::listAllowedUnits))));
    }

    private JsonNode listUnits(JsonNode input, AuthenticatedContext context) {
        UnitListRequest request = read(input, UnitListRequest.class);
        List<UnitView> items =
                directory().listActive(request.parentUnitId(), request.unitKind()).stream()
                        .map(UnitView::from)
                        .toList();
        return mapper.valueToTree(new UnitListResponse(items));
    }

    private JsonNode getUnit(JsonNode input, AuthenticatedContext context) {
        UnitGetRequest request = read(input, UnitGetRequest.class);
        return directory()
                .findActive(request.unitId())
                .<JsonNode>map(unit -> mapper.valueToTree(UnitGetResponse.found(unit)))
                .orElseGet(() -> mapper.valueToTree(UnitGetResponse.missing()));
    }

    private JsonNode createUnit(JsonNode input, AuthenticatedContext context) {
        UnitCreateRequest request = read(input, UnitCreateRequest.class);
        OrganizationDirectoryAccess directory = directory();
        String parentKind = null;
        if (request.parentUnitId() != null && !request.parentUnitId().isBlank()) {
            OrganizationDirectoryAccess.Unit parent =
                    directory
                            .findActive(request.parentUnitId())
                            .orElseThrow(
                                    () ->
                                            new IllegalArgumentException(
                                                    "parentUnitId not found or inactive"));
            parentKind = parent.unitKind();
        }
        OrganizationHierarchy.requireHostable(parentKind, request.unitKind());
        return mapper.valueToTree(
                UnitView.from(
                        directory.create(
                                request.unitId(),
                                request.unitKind(),
                                request.displayName(),
                                request.parentUnitId())));
    }

    private JsonNode updateUnit(JsonNode input, AuthenticatedContext context) {
        UnitUpdateRequest request = read(input, UnitUpdateRequest.class);
        return mapper.valueToTree(
                UnitView.from(
                        directory()
                                .update(
                                        request.unitId(),
                                        request.displayName(),
                                        request.expectedRevision())));
    }

    private JsonNode disableUnit(JsonNode input, AuthenticatedContext context) {
        UnitDisableRequest request = read(input, UnitDisableRequest.class);
        return mapper.valueToTree(
                UnitView.from(directory().disable(request.unitId(), request.expectedRevision())));
    }

    private JsonNode bindNode(JsonNode input, AuthenticatedContext context) {
        UnitBindNodeRequest request = read(input, UnitBindNodeRequest.class);
        return mapper.valueToTree(
                UnitView.from(
                        directory()
                                .bindFrameworkNode(
                                        request.unitId(),
                                        request.frameworkNodeId(),
                                        request.expectedRevision())));
    }

    private JsonNode clearNode(JsonNode input, AuthenticatedContext context) {
        UnitClearNodeRequest request = read(input, UnitClearNodeRequest.class);
        return mapper.valueToTree(
                UnitView.from(
                        directory()
                                .clearFrameworkNode(request.unitId(), request.expectedRevision())));
    }

    private JsonNode materializeParentRelation(JsonNode input, AuthenticatedContext context) {
        UnitMaterializeParentRequest request = read(input, UnitMaterializeParentRequest.class);
        return mapper.valueToTree(
                UnitView.from(
                        directory()
                                .materializeParentRelation(
                                        request.unitId(), request.expectedRevision())));
    }

    private JsonNode bindMember(JsonNode input, AuthenticatedContext context) {
        MemberBindRequest request = read(input, MemberBindRequest.class);
        String memberId =
                request.memberId() == null || request.memberId().isBlank()
                        ? "mem_" + UUID.randomUUID()
                        : request.memberId();
        return mapper.valueToTree(
                MemberView.from(
                        directory().bindMember(memberId, request.humanRef(), request.unitId())));
    }

    private JsonNode getMember(JsonNode input, AuthenticatedContext context) {
        MemberGetRequest request = read(input, MemberGetRequest.class);
        return directory()
                .findMember(request.memberId())
                .<JsonNode>map(member -> mapper.valueToTree(MemberGetResponse.found(member)))
                .orElseGet(() -> mapper.valueToTree(MemberGetResponse.missing()));
    }

    private JsonNode listMembers(JsonNode input, AuthenticatedContext context) {
        MemberListRequest request = read(input, MemberListRequest.class);
        List<MemberView> items =
                directory().listMembers(request.humanRef(), request.unitId()).stream()
                        .map(MemberView::from)
                        .toList();
        return mapper.valueToTree(new MemberListResponse(items));
    }

    private JsonNode disableMember(JsonNode input, AuthenticatedContext context) {
        MemberDisableRequest request = read(input, MemberDisableRequest.class);
        return mapper.valueToTree(
                MemberView.from(
                        directory().disableMember(request.memberId(), request.expectedRevision())));
    }

    private JsonNode setDataScope(JsonNode input, AuthenticatedContext context) {
        DataScopeSetRequest request = read(input, DataScopeSetRequest.class);
        String scopeId =
                request.scopeId() == null || request.scopeId().isBlank()
                        ? "scp_" + UUID.randomUUID()
                        : request.scopeId();
        String unitIdsJson =
                request.unitIds() == null ? "[]" : mapper.valueToTree(request.unitIds()).toString();
        return mapper.valueToTree(
                DataScopeView.from(
                        directory()
                                .setDataScope(
                                        scopeId,
                                        request.memberId(),
                                        request.scopeKind(),
                                        unitIdsJson)));
    }

    private JsonNode getDataScope(JsonNode input, AuthenticatedContext context) {
        DataScopeGetRequest request = read(input, DataScopeGetRequest.class);
        return directory()
                .findActiveDataScope(request.memberId())
                .<JsonNode>map(scope -> mapper.valueToTree(DataScopeGetResponse.found(scope)))
                .orElseGet(() -> mapper.valueToTree(DataScopeGetResponse.missing()));
    }

    private JsonNode resolveDataScope(JsonNode input, AuthenticatedContext context) {
        DataScopeResolveRequest request = read(input, DataScopeResolveRequest.class);
        boolean allowed = directory().resolveAllowed(request.humanRef(), request.unitId());
        return mapper.valueToTree(new DataScopeResolveResponse(allowed));
    }

    private JsonNode listAllowedUnits(JsonNode input, AuthenticatedContext context) {
        DataScopeListAllowedRequest request = read(input, DataScopeListAllowedRequest.class);
        if (request.humanRef() == null || request.humanRef().isBlank())
            throw new IllegalArgumentException("humanRef is required");
        List<String> unitIds = directory().listAllowedUnits(request.humanRef());
        return mapper.valueToTree(new DataScopeListAllowedResponse(unitIds));
    }

    private OrganizationDirectoryAccess directory() {
        return pluginContext.service(SERVICE_DIRECTORY, OrganizationDirectoryAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record UnitView(
            String unitId,
            String unitKind,
            String displayName,
            String parentUnitId,
            String frameworkNodeId,
            String parentRelationId,
            String status,
            long revision) {
        static UnitView from(OrganizationDirectoryAccess.Unit unit) {
            return new UnitView(
                    unit.unitId(),
                    unit.unitKind(),
                    unit.displayName(),
                    unit.parentUnitId(),
                    unit.frameworkNodeId(),
                    unit.parentRelationId(),
                    unit.status(),
                    unit.revision());
        }
    }

    private record UnitListRequest(String parentUnitId, String unitKind) {}

    private record UnitListResponse(List<UnitView> items) {}

    private record UnitGetRequest(String unitId) {}

    private record UnitGetResponse(
            boolean found,
            String unitId,
            String unitKind,
            String displayName,
            String parentUnitId,
            String frameworkNodeId,
            String parentRelationId,
            String status,
            Long revision) {
        static UnitGetResponse found(OrganizationDirectoryAccess.Unit unit) {
            return new UnitGetResponse(
                    true,
                    unit.unitId(),
                    unit.unitKind(),
                    unit.displayName(),
                    unit.parentUnitId(),
                    unit.frameworkNodeId(),
                    unit.parentRelationId(),
                    unit.status(),
                    unit.revision());
        }

        static UnitGetResponse missing() {
            return new UnitGetResponse(false, null, null, null, null, null, null, null, null);
        }
    }

    private record UnitCreateRequest(
            String unitId, String unitKind, String displayName, String parentUnitId) {}

    private record UnitUpdateRequest(String unitId, String displayName, long expectedRevision) {}

    private record UnitDisableRequest(String unitId, long expectedRevision) {}

    private record UnitBindNodeRequest(
            String unitId, String frameworkNodeId, long expectedRevision) {}

    private record UnitClearNodeRequest(String unitId, long expectedRevision) {}

    private record UnitMaterializeParentRequest(String unitId, long expectedRevision) {}

    private record MemberView(
            String memberId, String humanRef, String unitId, String status, long revision) {
        static MemberView from(OrganizationDirectoryAccess.Member member) {
            return new MemberView(
                    member.memberId(),
                    member.humanRef(),
                    member.unitId(),
                    member.status(),
                    member.revision());
        }
    }

    private record MemberBindRequest(String memberId, String humanRef, String unitId) {}

    private record MemberGetRequest(String memberId) {}

    private record MemberListRequest(String humanRef, String unitId) {}

    private record MemberListResponse(List<MemberView> items) {}

    private record MemberDisableRequest(String memberId, long expectedRevision) {}

    private record MemberGetResponse(
            boolean found,
            String memberId,
            String humanRef,
            String unitId,
            String status,
            Long revision) {
        static MemberGetResponse found(OrganizationDirectoryAccess.Member member) {
            return new MemberGetResponse(
                    true,
                    member.memberId(),
                    member.humanRef(),
                    member.unitId(),
                    member.status(),
                    member.revision());
        }

        static MemberGetResponse missing() {
            return new MemberGetResponse(false, null, null, null, null, null);
        }
    }

    private record DataScopeView(
            String scopeId,
            String memberId,
            String scopeKind,
            String unitIdsJson,
            String status,
            long revision) {
        static DataScopeView from(OrganizationDirectoryAccess.DataScope scope) {
            return new DataScopeView(
                    scope.scopeId(),
                    scope.memberId(),
                    scope.scopeKind(),
                    scope.unitIdsJson(),
                    scope.status(),
                    scope.revision());
        }
    }

    private record DataScopeSetRequest(
            String scopeId, String memberId, String scopeKind, List<String> unitIds) {}

    private record DataScopeGetRequest(String memberId) {}

    private record DataScopeResolveRequest(String humanRef, String unitId) {}

    private record DataScopeResolveResponse(boolean allowed) {}

    private record DataScopeListAllowedRequest(String humanRef) {}

    private record DataScopeListAllowedResponse(List<String> unitIds) {}

    private record DataScopeGetResponse(
            boolean found,
            String scopeId,
            String memberId,
            String scopeKind,
            String unitIdsJson,
            String status,
            Long revision) {
        static DataScopeGetResponse found(OrganizationDirectoryAccess.DataScope scope) {
            return new DataScopeGetResponse(
                    true,
                    scope.scopeId(),
                    scope.memberId(),
                    scope.scopeKind(),
                    scope.unitIdsJson(),
                    scope.status(),
                    scope.revision());
        }

        static DataScopeGetResponse missing() {
            return new DataScopeGetResponse(false, null, null, null, null, null, null);
        }
    }
}
