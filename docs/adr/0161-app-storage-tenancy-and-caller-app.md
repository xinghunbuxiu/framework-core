# ADR-0161: APP 存储租户隔离与可信 CallerApp

- Status: Accepted
- Date: 2026-12-23
- Decision owners: Framework Core
- Relates to: ADR-0008, ADR-0009, ADR-0039, ADR-0041, ADR-0160

## Context

ADR-0160 已让 Storage PROVIDER 可引用 Integration Connection。
但 Storage 仍接受请求体中的 `ownerAppCode`，且 PROVIDER 无按 APP 归属、默认 Provider 全局唯一
（`storage.local.default`）。这无法保证「APP 只能碰自己的空间」。

目标心智（framework-core only）：类似 Android 私有目录——系统认 APP 身份并划默认空间；
S3 等为该 APP 的可选扩展配置，不是第二套业务存储。

## Decision

1. **可信调用方**：引入 `CallerApp(appNodeId, ownerAppCode)`。
   - 仅从 `AuthenticatedContext`（SERVICE 令牌校验后写入的属性）解析。
   - 请求体 / 路径中的 `ownerAppCode` **不是**身份凭证；若出现则必须与 CallerApp 一致，否则拒绝。
2. **`ownerAppCode` 来源**：ACTIVE 的 `SYS/APP` Node 的 attributes.`appCode`
   （稳定字符串，与既有 Secret/Connection 的 `ownerAppCode` 列对齐）。
   缺失则 fail closed（不得回退到请求参数或 Node 显示名冒充）。
3. **默认空间**：每个 APP 一份 LOCAL Provider（`storage.local.<appCode>`，prefix
   `apps/<appCode>/`），作为该 APP 的默认；唯一默认约束改为按 `owner_app_code`。
4. **懒创建**：该 APP 首次需要默认存储时由 Host ensure；不在此 ADR 绑定旧平台「启动上报」流程。
5. **Connection 使用**：Storage 解析 `connectionId` 时，Connection.`ownerAppCode` 必须等于
   CallerApp.`ownerAppCode`（跨 APP 共享授权另立项；本 ADR 默认拒绝）。
6. **生命周期**：Provider / Connection / Secret 非 ACTIVE 时，I/O 立即拒绝。
7. **live MinIO/RustFS**：以 S3 兼容 API 验收；仓库内用 Testcontainers 跑真实 S3 服务
   （`S3CompatibleBlobStoreMinioTest`，CI 用 Adobe S3Mock 以保证镜像可拉；客户端
   path-style 与 MinIO/RustFS 相同）。不得用进程内内存 Mock 冒充；外部生产桶仍非本 ADR 范围。
8. **激活门闩**：`SYS/APP` `activatePending` 前必须已有唯一 `attributes.appCode`；
   `core.app.register` 必填 `appCode`。存量补码见 `docs/runbooks/APP_CODE_BACKFILL.md`。
9. NodeAttr 写入校验 `appCode` 唯一性。

## Consequences

- Gate Storage / Integration 绑定类 handler 改为依赖 CallerApp。
- 全局 `storage.local.default` 降为平台遗留/内部用途或迁移进按 APP 默认。
- ADR-0160 第 10 条「跨 APP 共享 OUT OF V1」仍成立；本 ADR 不实现共享授权表。
- objectId 全局主键导致的命名探测/抢占由 **ADR-0162** 收口为 `(ownerAppCode, objectId)` 唯一。
