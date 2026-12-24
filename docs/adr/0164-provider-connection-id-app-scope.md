# ADR-0164: Storage providerId / Integration connectionId 作用域为 APP 内唯一

- Status: Accepted
- Date: 2026-12-24
- Decision owners: Framework Core
- Relates to: ADR-0160, ADR-0161, ADR-0162, ADR-0163

## Context

ADR-0161/0162/0163 已收口对象、报表与 Connection Gate 读写，但
`provider_id` / `connection_id`（及 webhook `event_id` / sync `job_id`）仍是
**全平台主键**。App B 用 App A 的 id create → 全局 `409`，存在性预言机与命名抢占。

Storage PROVIDER 存 `connection_id` 时只带本行 `owner_app_code`；Connection 复合主键后
Lookup 必须按 `(owner, connectionId)` 解析。

## Decision

1. **`providerId` APP-local**：PK `(owner_app_code, provider_id)`；`owner_app_code` NOT NULL
   （存量 NULL → `legacy.unscoped`）。
2. **`connectionId` APP-local**：PK `(owner_app_code, connection_id)`。
3. **webhook `eventId` / sync `jobId` APP-local**：PK `(owner_app_code, event_id|job_id)`；
   子表冗余 `owner_app_code`，FK 为 `(owner_app_code, connection_id)`。
4. **sync resource/mapping**：PK `(owner_app_code, connection_id, resource_type)`。
5. **冲突语义**：同 APP 重复 → 409；跨 APP 同名 → 各自成功。
6. **错主与不存在不可区分**。
7. **Lookup / Storage 绑定 Connection**：必须 `findActive(connectionId, ownerAppCode)`。
8. **不改** Secret `ref_id`；Payment/Device/Messaging 等业务目录另立项。

## Consequences

- Flyway V123；Gate create 存在性检查按 `(owner, id)`。
- Host `findActiveProvider(id)` / `findActive(connectionId)` 无 owner 时不得跨 APP 命中
  （仅遗留兼容：无匹配或歧义 → empty）。
