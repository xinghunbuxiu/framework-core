# ADR-0137: Device 本地命令传输

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0103

## Context

ADR-0103 仅受理命令（ACCEPTED），无传输 Runner。批次 C 要求真实投递副作用或诚实 BLOCKED；不得把受理写成设备已执行。

## Decision

1. `DeviceCommandDeliveryRunner` 在 `io.framework.device` ACTIVE 时轮询全局 ACCEPTED。
2. `LocalDeviceTransport`：仅当设备 `externalRef` 以 `local:` 开头时写入可验证 ACK `result_json`（`transport=local`/`acked=true`）；
   其他设备 → fail-closed BLOCKED。
3. 成功 → `markCommandCompleted`；失败 → `markCommandFailed`（result 含 error）。
4. **非目标**：MQTT/厂商协议、OTA、离线重连队列、DISPATCHED 中间态、超时取消。

## Consequences

- ACCEPTED 在插件 ACTIVE 时不再长期悬挂；local 模拟证明 Runner 有副作用，不代表真实外设协议已接通。
