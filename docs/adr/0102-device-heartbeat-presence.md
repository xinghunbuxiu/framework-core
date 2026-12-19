# ADR-0102: Device — 心跳 / 在线态（presence）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0101

## 背景

ADR-0101 只登记设备身份。App/边缘代理需要上报「还活着」并查询最近一次见到时间，
且不应为此改写设备材料 revision（心跳高频，与 create/update/disable 并发）。

## 决定

### 1. Host 列（`fw_plugin_device`）

- `last_seen_at` TIMESTAMPTZ 可空
- `presence` VARCHAR(16)：`UNKNOWN` | `ONLINE` | `OFFLINE`（创建默认 `UNKNOWN`）

### 2. Gate

- `device.heartbeat`（EXTERNAL）
- 入参：`deviceId`；可选 `presence`（默认 `ONLINE`）；可选 `seenAt`（ISO-8601，默认服务端 now）
- 设备须 `ACTIVE`；禁用 fail-closed
- **不**要求 / **不**递增 `revision`

### 3. 读模型

`device.get` / `list` / `resolve` 响应带出 `presence`、`lastSeenAt`。

## 非目标

- Framework 定时判定离线（由 App/调度按阈值策略调 heartbeat 或标 OFFLINE）
- 推送指令、会话通道、遥测时序库
- OTA

## 后果

边缘代理可经 Gate 轻量报活；材料变更仍走 update/disable 的 revision 护栏。
