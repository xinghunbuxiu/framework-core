# ADR-0166: Device / Messaging 业务 ID 作用域为 APP 内唯一

- Status: Accepted
- Date: 2026-12-24
- Decision owners: Framework Core
- Relates to: ADR-0046, ADR-0052, ADR-0101, ADR-0103, ADR-0132, ADR-0161, ADR-0165

## Context

ADR-0161…0165 已收口 Storage / Integration / Reporting / Payment。
Device（`deviceId`/`commandId`）与 Messaging（`channelId`/`messageId`/inbox/receipt）
仍是全平台主键；Device Gate 信任请求体 `ownerAppCode`，Messaging 甚至无 owner 列。
多 App 同库时：跨 App create `409` 预言机、get/list/mutate 串读写。

## Decision

1. **Device**：PK `(owner_app_code, device_id)`；command 加 owner，PK `(owner, command_id)`；
   use 行戳记 owner；Gate 全部 CallerApp。
2. **Messaging**：channel/message/inbox/receipt 加 `owner_app_code`；复合 PK；
   message/inbox/receipt FK 带 owner；Gate 全部 CallerApp。
3. **冲突语义**：同 APP 重复 → 409；跨 APP 同名 → 各自成功。
4. **错主与不存在不可区分**。
5. **存量**：空 owner → `legacy.unscoped`；command/message 从父行回填。
6. **Host runner** 可全局 poll ACCEPTED；完成/失败按行上 owner 定位。
7. **插件规范**：凡一等插件持久化「按 App 租用」的客户端可选 ID 目录/账本，须遵循本模式；
   刻意平台共享的目录须在 ADR 明示，不得默认可跨 App 读写。

## Consequences

- Flyway V125；Device/Messaging SPI/Host/Plugin 对齐 ADR-0165。
- Workflow/Search/AI/Scheduler：ADR-0167 + Flyway V126（APP_OWNED）。  
- Event/Organization：ADR-0168（PLATFORM_SHARED，不迁 owner）。
