# ADR-0168: Event / Organization 明示为平台共享（非 APP_OWNED）

- Status: Accepted
- Date: 2026-12-24
- Decision owners: Framework Core
- Relates to: ADR-0032, ADR-0035, ADR-0042, ADR-0109, ADR-0129, ADR-0166, ADR-0167

## Context

ADR-0166/0167 把「按 App 租用」的业务 ID 收口为 Host `(owner_app_code, id)` +
`AppScope`。Event Center 与 Organization Directory 仍是**全局主键**，且插件侧无
`CallerApps` / `ownerAppCode`。若默认可跨 App 读写，会与「错主≡缺失」模型混淆；
若不写明，后续迁移会误把它们也改成 APP_OWNED。

## Decision

### 1. 两种 Host 存模式（0167 补全）

| 模式 | 含义 | PK | 默认可见性 |
|------|------|-----|-----------|
| **APP_OWNED** | 材料归某 App | `(owner_app_code, id)` | 仅本 App（`AppScope`）；错主≡缺失 |
| **PLATFORM_SHARED** | 机构/平台 spine 或总线词汇 | 全局 `id` | 凡有 Gate/`APP.GRANTS_ACTION` 即可调；**不**按行 owner 隔离 |

刻意共享的目录/账本**必须**本 ADR（或后继）点名；禁止靠猜 id 当授权。

### 2. Organization Directory → PLATFORM_SHARED

- 表：`fw_plugin_organization_*`（unit / member / DataScope / parent / node bind 等）。
- 理由：一机构多 App 共用组织树与成员（ADR-0109）；**不**改为 APP_OWNED。
- 隔离面：谁能调 `organization.*` 由平台关系决定；业务域数据仍在各 App 自有 Host。

### 3. Event Center → PLATFORM_SHARED

- 表：`fw_plugin_event_type`、`fw_plugin_event_outbox`、`fw_plugin_event_subscription`、
  `fw_plugin_event_delivery`（及投递 claim 相关列）。
- 理由：类型目录是平台词汇（如 `framework.ping`）；outbox/订阅/投递是进程内总线，
  Scheduler/Workflow 等跨插件按**全局** `eventTypeId` / `eventId` / `subscriptionId` 协作。
- 隔离面：发布/订阅/读回均须对应 Gate action 授权；**不**引入 `owner_app_code`。
- 非目标：按 App 分片的私有事件命名空间、跨 App 事件 ACL 表（另立项）。

### 4. 实现约束

- Host：`EventOutboxService` / `OrganizationDirectoryService` **不得**对行 PK 使用
  `AppScope.requireOwnerAppCode`；Gate 仍可绑定 `AppScope`（供同请求其它 Host 用）。
- 插件：继续不调租户 API（与 ADR-0167 一致）。
- 测试：Event/Organization HostInstall **不要求**为业务断言包 `AppScope.enter`
  （与 APP_OWNED HostInstall 区分）。

## Consequences

- ADR-0166「Event/Organization 另立项」由本 ADR 关闭。
- ADR-0167 业务 Host 迁移清单：APP_OWNED 批已完；PLATFORM_SHARED 仅此两族（v1）。
- 若未来某事件类型或组织切片要 APP 私有，须新 ADR + 迁移，不得静默加 owner 列。
