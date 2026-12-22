# ADR-0141: 跨插件组合验收矩阵（批次 D4）

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0131–0145

## Context

批次 D 退出条件要求跨插件调用仍经 Gate/Auth，且组合失败可追踪。本决策冻结**当前 main 已证明 / 未证明**的组合路径，避免把文档愿望标成 DONE。

## Decision — 验收矩阵

| 组合 | 现状 | 证据 / 缺口 |
|------|------|-------------|
| Scheduler → Event | **PARTIAL** | ADR-0131 Runner 可写 Outbox；须 Event SPI ACTIVE |
| Scheduler → Gate | **PARTIAL** | ADR-0131 `EventGateInvoker`；无端到端部署冒烟 |
| Event → Integration | **PARTIAL** | Event 投递可 `gate:`；Integration webhook/sync 独立账本；无专用组合测试 |
| Workflow → Gate (PASS) | **PARTIAL** | ADR-0133 PASS 可 Gate invoke |
| Workflow → Messaging | **PARTIAL** | ADR-0145 MESSAGE 节点 → `appendAccepted`；须 Messaging ACTIVE |
| Reporting → Storage | **PARTIAL** | ADR-0144/0154 persistStorage put + optional downloadPresign；须 Storage ACTIVE |
| Reporting → Organization DataScope | **PARTIAL** | ADR-0140 `params.unitId` → resolveAllowed |
| Search → Organization DataScope | **PARTIAL** | ADR-0142/0153 `query.unitId` → resolveAllowed + hit body.unitId 过滤 |
| AI → Gate / Tool Calling | **OUT OF V1** | ADR-0136 local echo only；无 Tool Calling |
| Device → 真实外设 | **BLOCKED** | ADR-0137 仅 `local:`；非 local fail-closed |
| Payment → 沙箱渠道 | **BLOCKED** | ADR-0138/0143 配置层 CONFIG-READY；无商户凭证 live e2e |

## Rules

1. 跨插件不得绕过 Gate/Auth 或独占 SPI ACTIVE 门控。
2. 未接线组合保持 **NOT WIRED** / **BLOCKED** / **OUT OF V1**，不得用文档冒充完成。
3. Workflow→Messaging（ADR-0145）与 Reporting→Storage（ADR-0144）为最小 opt-in 接线；不得标 DONE。

## Consequences

- 批次 D 整体 **PARTIAL**：D1–D3 有代码切片；D4 矩阵随 ADR-0143–0145 更新。
- 后续加深组合须新 ADR + 测试，不得把 PARTIAL 改写为 DONE 而不改代码。
