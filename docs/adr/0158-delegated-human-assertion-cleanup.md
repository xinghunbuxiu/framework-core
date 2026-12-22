# ADR-0158: Delegated HUMAN assertion 过期行有界清理

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0020

## Context

ADR-0020 将 `fw_auth_gate_delegated_human_assertion` 定为运营生命周期表，并留下「自动清理/保留」未实现。高流量 MCP 下过期行会累积。

## Decision

1. `DelegatedHumanAssertionService.purgeExpired(cutoff, limit)`：删除 `expires_at < cutoff` 的行（含已 `consumed_at`），按 `expires_at` 升序单批最多 `limit`（1..5000）。
2. `DelegatedHumanAssertionCleanupScheduler`：`cutoff = now(UTC) - retention`；默认 `retention=PT24H`、`interval=300000ms`、`batch-size=500`。
3. 配置：`framework.auth.delegated-assertion-retention`（正、≤PT30D）、`…-cleanup-interval`、`…-cleanup-batch-size`。
4. **非目标**：通用审计 retention/export/WORM；不删除未过期行；不清理 OAuth access token。

## Consequences

- 过期断言运营行可受控回收；ADR-0020 Remaining #2 关闭。
- PostgreSQL 证明：`DelegatedHumanAssertionPurgePostgresTest` 覆盖 cutoff / batch limit / 未过期保留。
