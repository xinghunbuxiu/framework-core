# ADR-0032: Organization Directory — MERCHANT / ORGANIZATION / STORE

- Status: Accepted
- Date: 2026-12-16
- Decision owners: Framework Core
- Relates to: ADR-0008, ADR-0026, DELIVERY_CONTROL §1

## Context

旧单体 `TenantService` 在 Node 目录上实现了商户 / 组织 / 门店树与 DataScope。
新 Framework 已具备通用 Node 父子能力，但**没有**业务组织树。

`DELIVERY_CONTROL` 明确：组织/门店业务工作流由 App/Plugin 拥有，不得投机性拉进 Core。
App 注册只创建 App/Instance/Identity；读树须经 Gate 精确 action 授权（ADR-0008）。

## Decision

1. 一等插件 `io.framework.organization` 贡献 Host Node
   `APP.io.framework.organization/DIRECTORY`（非 `SYS/*`，非旧 TenantService 搬迁）。
2. 首片 Gate actions：
   - `organization.unit.list`
   - `organization.unit.get`
   - `organization.unit.create`
   - `organization.unit.update`
   - `organization.unit.disable`（revision 守卫的软禁用）
3. 持久记录（插件域新 schema，Host DB 仅作一等插件共享存储）：
   - `unitId`, `unitKind`（`MERCHANT` | `ORGANIZATION` | `STORE`）,
     `displayName`, `parentUnitId`（可空）, `status`, `revision`, 时间戳
   - **禁止**迁入旧表、DataScope、merchant 编码旁路列、TENANT/GROUP/SITE 兼容别名
4. 层级规则在**插件**内校验（Host store 只做持久化与父行存在性）：
   - 根节点：`parentUnitId` 为空 ⇒ `unitKind` 必须为 `MERCHANT`
   - `MERCHANT` 可挂 `MERCHANT` / `ORGANIZATION` / `STORE`
   - `ORGANIZATION` 可挂 `ORGANIZATION` / `STORE`
   - `STORE` 仅可挂 `ORGANIZATION`（场所下不嵌套场所）
5. 插件声明 Framework 服务（声明 ≠ 授权；安装并 ACTIVE 后 Host 注册 SPI，管理员再 grant）：
   - `framework.organization.directory` / `1.0.0`（仅可授予 `io.framework.organization`；禁用/卸载时注销进程内注册）
6. App 获取方式：对上述 EXTERNAL actions 走 request → 审批 → `APP.GRANTS_ACTION` → Gate 调用。
   Framework 不因 App 注册自动暴露整棵树。

## Non-goals

- 迁入旧 `TenantService` / `FwMerchant` / DataScope / 角色模板
- Core 内建「租户引擎」或通用 Scope Evaluator
- 成员归属、跨租户查询（后续 ADR）；中央仓/中央厨房种类见 ADR-0073

## Consequences

- 组织树可独立安装；未安装不阻断 Core。
- 业务数据归属插件表；Gate 响应仅元数据，无兼容字段。
- 后续成员/DataScope 以新 Node/ADR 扩展，不回溯兼容旧词汇。
