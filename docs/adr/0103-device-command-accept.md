# ADR-0103: Device — 指令受理账本（accept / complete / fail）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0101, ADR-0102, ADR-0052

## 背景

设备登记与心跳已齐。App 需要向设备下发**意图指令**并留下可查询证据，但
Framework 不得内置厂商协议/驱动执行。对齐 Messaging send-accept：先 durable
ACCEPTED，由边缘代理/App 拉取并回报结果。

## 决定

### 1. Host 表 `fw_plugin_device_command`

- `command_id` PK
- `device_id` FK → ACTIVE 设备
- `command_type` 不透明字符串（如 `REBOOT` / `PRINT`；业务语义由调用方约定）
- `payload_json` JSONB
- `result_json` JSONB 可空（完成时写入）
- `status`：`ACCEPTED` | `COMPLETED` | `FAILED`
- `revision`、时间戳

### 2. Gate

| Action | 语义 |
|---|---|
| `device.command.accept` | 设备须 ACTIVE；写入 ACCEPTED；**不**执行外设 |
| `device.command.get` | 按 commandId 读 |
| `device.command.list-accepted` | 按 deviceId 列出 ACCEPTED（边缘拉取） |
| `device.command.complete` | ACCEPTED→COMPLETED；可选 resultJson；revision 护栏 |
| `device.command.fail` | ACCEPTED→FAILED；可选 resultJson；revision 护栏 |

### 3. SPI

扩展 `framework.device.registry`（同 Messaging 扩 channel SPI），不另立服务。

## 非目标

- Framework 进程内执行打印/重启/MQTT/BLE
- 定时重试、DLQ UI、指令模板引擎
- OTA 分发

## 后果

App 经 Gate 受理指令；边缘代理 list-accepted → 本地执行 → complete/fail。
