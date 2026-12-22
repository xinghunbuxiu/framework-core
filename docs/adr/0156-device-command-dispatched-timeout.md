# ADR-0156: Device 命令 DISPATCHED 与投递超时

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0137

## Context

整改要求 DISPATCHED 中间态与超时/迟到 ACK。真实外设协议仍 BLOCKED。

## Decision

1. 状态机：`ACCEPTED` → `DISPATCHED` → `COMPLETED|FAILED`；Gate `complete`/`fail` 仍可从 `ACCEPTED` 或 `DISPATCHED` 终态化。
2. Runner：先 `markCommandDispatched`，再 `LocalDeviceTransport.deliver`，成功 `COMPLETED`；失败 `FAILED`。
3. 超时：`DISPATCHED` 且 `updated_at` 早于 `now - dispatch-timeout-seconds`（默认 300，范围 5..86400）→ `FAILED` + `TIMED_OUT`。
4. 迟到 ACK：已终态命令不再接受 complete（revision/status 冲突）；不实现离线重连。
5. **非目标 / BLOCKED**：真实协议、OTA、厂商私有协议、密钥轮换专属恢复。

## Consequences

- local 设备路径具备中间态与超时；外设协议仍诚实 BLOCKED。
