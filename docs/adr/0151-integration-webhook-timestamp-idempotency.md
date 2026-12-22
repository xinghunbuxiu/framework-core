# ADR-0151: Integration Webhook 时间窗与重复投递软 ACK

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0107, ADR-0108, ADR-0117

## Context

整改要求 Webhook 校验签名/时间戳/重放窗口，并验证重复投递幂等。HMAC（ADR-0108）已存在；重复 `eventId` 此前在存储层冲突 fail-closed，不利于对方重试 ACK。

## Decision

1. `webhook.accept` 可选 `timestampEpochSeconds`（Unix 秒）。当 Secret 配置了 `webhookHmacSecret` 且本字段出现时，校验与服务器时间偏差 ≤ ±300s；缺省字段则跳过时间窗（兼容旧客户端）。
2. 签名校验仍在时间窗之前（HMAC 失败不落账）。
3. 若 `eventId` 已存在：返回 `accepted=true`、`duplicate=true`，带回已有 `status`/`connectionId`，**不**再次 fan-out Sync，不抛冲突。
4. 新受理：`duplicate=false`；`enqueueSync` 行为不变（ADR-0117）。
5. **非目标**：按连接器定制窗口、nonce 账本、强制所有客户端带时间戳、跨连接共享幂等键。

## Consequences

- 重复投递可软 ACK；带时间戳的 HMAC 客户端获得重放窗口；旧客户端仍可用。
