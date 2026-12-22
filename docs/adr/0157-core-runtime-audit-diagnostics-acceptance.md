# ADR-0157: Core 插件运行时与审计诊断验收边界

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0004, ADR-0008, ADR-0013, ADR-0025

## Context

整改 4.3/4.4 要求核实启停残留入口、ClassLoader 非沙箱、业务与安全审计分离、日志脱敏与可定位诊断。

## Decision

1. **4.3 Gate/SPI 残留**：disable/失败补偿路径先 `ExclusiveHostStoreSpiLifecycle.unregisterForOwner`，再 `gate.unregisterBatch` + drain；证据见 `PluginRuntimeCoordinatorPostgresTest`、`GateRegistryTest`、`ExclusiveHostStoreSpiLifecycleTest`、各 HostInstall disable 断言。
2. **ClassLoader**：仅类加载隔离，不是安全沙箱；仅可信插件（ADR-0004/0013）。
3. **单实例**：不扩张多实例生命周期；多实例 OUT OF V1。
4. **4.4 审计分离**：Gate 授权决策写 `fw_authz_decision_event.correlation_id`；业务账本（AI/Device/…）保持独立 ledger，不强制复制同一 correlation 列（OUT OF V1 全业务传播）。
5. **脱敏**：共享 `DiagnosticRedaction`；Integration `OutboundFailure.redact`；高风险运维动作经 Gate（cancel/replay/reencrypt）并写 authz 审计。
6. **诊断**：Runner `log.warn` + ledger `last_error`/`result_json`/`failureCode`；不新建通用审计导出 API。

## Consequences

- 4.3/4.4 以现有实现 + 本 ADR 验收为 DONE（诚实边界如上）；业务 ledger correlation 传播仍 OUT OF V1。
