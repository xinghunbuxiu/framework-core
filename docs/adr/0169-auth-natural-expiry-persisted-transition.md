# ADR-0169: Auth 自然过期的持久化状态转换

- Status: Accepted
- Date: 2026-12-24
- Decision owners: Framework Core
- Relates to: ADR-0005, V43–V46 / V52 audit ledgers, SERVICE credential expiry

## Context

HUMAN Session、HUMAN Refresh Token、OAuth Grant 在到达 `expires_at` 后已由在线校验拒绝使用，
但行状态常仍为 `ACTIVE`，台账无 `EXPIRE` 事件。SERVICE credential 已有
`ACTIVE → EXPIRED` 定时转换 + SYSTEM 审计；Session/Grant/Refresh 缺口已在
`IMPLEMENTATION_STATUS` / `SCHEMA_CONVERGENCE_AUDIT` 标明为 PARTIAL。

## Decision

1. **状态**：`fw_auth_human_session` / `fw_auth_human_refresh_token` 增加 `EXPIRED`；
   OAuth Grant 已有 `EXPIRED`（`revoked_at` 仍仅用于 `REVOKED`）。
2. **调度**：`AuthNaturalExpiryScheduler` 周期性调用 `AuthNaturalExpiryService.expireDue()`：
   - 将 `ACTIVE` 且 `expires_at <= now` 的 Session 改为 `EXPIRED` 并写审计；
   - 级联同 Session 下仍 `ACTIVE` 的 HUMAN Refresh Token → `EXPIRED`；
   - 级联同 Session 下仍 `ACTIVE` 的 OAuth Grant → `EXPIRED`；
   - 另扫独立到期的 `ACTIVE` OAuth Grant（Grant TTL 可短于 Session）。
3. **审计**：SYSTEM actor；`actor_system_code=AUTH_NATURAL_EXPIRY`；
   operation=`EXPIRE`；reason=`SESSION_EXPIRED` / `REFRESH_TOKEN_EXPIRED` / `GRANT_EXPIRED`。
4. **授权语义不变**：有效性仍以时间戳 + 状态双条件判定；调度只做 housekeeping，
   不得把「尚未落 EXPIRED」当成可继续使用的许可。
5. **非目标**：OAuth access/refresh token 行无 status 列的自然过期台账；通用 WORM/retention；
   HUMAN Credential 管理员 suspend/reset。

## Consequences

- Flyway V127 扩展 status / audit CHECK。
- 在线路径继续 fail closed；CI 用可控时钟或回拨 `expires_at` 证明转换与审计。
