# ADR-0167: Core 行隔离 + 平台 Gate/Auth 关系（插件不参与租户）

- Status: Accepted
- Date: 2026-12-24
- Decision owners: Framework Core
- Relates to: ADR-0008, ADR-0010, ADR-0038, ADR-0104, ADR-0109, ADR-0161…0166

## Context

0161–0166 用各插件 Gate handler 调 `CallerApps.require`、SPI 显式传 `ownerAppCode`
修了跨 App 串库。这把**租户逻辑推给插件**，与分层冲突：新插件会再漏；
平台已有的 App 注册 → Gate/Auth → `APP.GRANTS_ACTION` 等关系表也显得像摆设。

真实链路本应是：

1. App 注册（`attributes.appCode`）→ 平台安排 Gate / Auth  
2. 无 `APP.GRANTS_ACTION`（等）→ **不能调** action  
3. 有权调也不等于能碰别人的行 → Core **默认仅本 App**；非己且无显式跨 App 授权 → 等同不存在  

## Decision

### 1. 三层分工

| 层 | 职责 | 载体 |
|----|------|------|
| 平台关系 | App **能不能用** 某 action / 组合 | `APP.GRANTS_ACTION`、`AUTH.GRANTS_ACTION`、service_grant、node_binding、USES→`fw_node_relation` |
| Core Host | **数据归谁**；默认拒绝非己 | `AppScope`（请求绑定）+ Host 存 `(owner, id)` |
| 插件 | **仅**本插件业务 | 不调用租户 API；不读请求体 owner |

### 2. `AppScope`（Core 绑定，插件可选只读）

- Gate 鉴权成功后，若上下文含可信 CallerApp，Core **进入** `AppScope`；请求结束清除。
- APP 租用 Host 存：`AppScope` 绑定期间 **强制** `owner = AppScope.owner()`；传入的 owner 若冲突则拒绝；未绑定（runner/内部）须显式 owner（行上戳记）。
- 插件 Gate handler **不得**再 `CallerApps.require` 拼租户；Messaging 试点传 `null` owner，由 Host 从 `AppScope` 填充。

### 3. 默认拒绝

- 访问非本 App 材料 → 与不存在相同。  
- 跨 App 共享须平台关系 + ADR 明示，禁止靠猜 id。

### 4. 0161–0166

- 表复合 PK **保留**（Core 存实现）。  
- 停「逐插件租户 ADR」主线；其余表由 Core/`AppScope` 收口迁移。

## Consequences

- 插件作者：只写业务；隔离与鉴权是平台的事。  
- 直接单测 handler 时须 `AppScope.enter`（或走 `GateDispatcher`）。  
- Organization / Event 为 **PLATFORM_SHARED**（ADR-0168），不改为 APP_OWNED。
