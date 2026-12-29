package io.framework.api.organization;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 组织目录：单元、成员、DataScope、可选 Framework Node 绑定。
 *
 * <p>服务标识：{@code framework.organization.directory} / {@code 1.0.0}（ADR-0032/0044/0045/0074/0150）。
 */
public interface OrganizationDirectoryAccess {
    String SERVICE_ID = "framework.organization.directory";
    String CONTRACT_VERSION = "1.0.0";

    record Unit(
            String unitId,
            String unitKind,
            String displayName,
            String parentUnitId,
            String frameworkNodeId,
            String parentRelationId,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record Member(
            String memberId,
            String humanRef,
            String unitId,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record DataScope(
            String scopeId,
            String memberId,
            String scopeKind,
            String unitIdsJson,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    Unit create(String unitId, String unitKind, String displayName, String parentUnitId);

    Unit update(String unitId, String displayName, long expectedRevision);

    /** 软禁用；受 revision 守卫。 */
    Unit disable(String unitId, long expectedRevision);

    /** 绑定 Framework Node；若父子两端均已就绪则按 ADR-0106 自动物化 {@code CONTAINS}。 */
    Unit bindFrameworkNode(String unitId, String frameworkNodeId, long expectedRevision);

    Unit clearFrameworkNode(String unitId, long expectedRevision);

    /**
     * 将目录父边镜像为 Core {@code CONTAINS}（ADR-0074/0106；修复/重物化）。 要求父子均已 bind-node；SoT 仍是 {@code
     * parent_unit_id}。
     */
    Unit materializeParentRelation(String unitId, long expectedRevision);

    List<Unit> listActive(String parentUnitId, String unitKind);

    Optional<Unit> findActive(String unitId);

    /** 含禁用行，供 DataScope 祖先行走。 */
    Optional<Unit> findAny(String unitId);

    Member bindMember(String memberId, String humanRef, String unitId);

    Member disableMember(String memberId, long expectedRevision);

    Optional<Member> findMember(String memberId);

    List<Member> listMembers(String humanRefOrNull, String unitIdOrNull);

    DataScope setDataScope(String scopeId, String memberId, String scopeKind, String unitIdsJson);

    Optional<DataScope> findActiveDataScope(String memberId);

    /** 按 humanRef + unitId 判定是否允许（无 ACTIVE 成员或无 ACTIVE scope → false）。 */
    boolean resolveAllowed(String humanRef, String unitId);

    /** 展开 humanRef 在全部 ACTIVE 成员 DataScope 下允许的 unitId（去重、仅 ACTIVE 单元）。 */
    List<String> listAllowedUnits(String humanRef);
}
