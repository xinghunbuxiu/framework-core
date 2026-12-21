# ADR-0101: Device — 通用设备登记目录首片

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0028, ADR-0038, PLUGIN_AUTHORING, PLUGIN_ECOSYSTEM_PLAN

## 背景

收银终端、打印机、扫码枪、网关等需要 Framework 级**设备身份与作用域绑定**，
供各业务 App 经 Gate 解析。旧单体曾把 device 与 Secret/支付混在同一服务面
（见 ADR-0028 背景）。设备能力应为一等插件，**不**承载门店运营流程、固件 OTA、
厂商协议或 App 业务 RBAC。

## 决定

1. 一等插件 `io.framework.device`，贡献 `APP.io.framework.device/DEVICE`。
2. Host 表：
   - `fw_plugin_device`：设备材料（kind / externalRef / credentialSecretRef / ownerAppCode /
     frameworkNodeId / status）
   - `fw_plugin_device_use`：不透明 `scope_ref` USES 绑定（对齐 ADR-0038）
3. 独占 SPI `framework.device.registry` / `1.0.0`，仅授予本插件；ACTIVE 时注册。
4. Gate（EXTERNAL）首片：
   - `device.list|get|create|update|disable`
   - `device.bind-node|clear-node`
   - `device.bind-scope|unbind-scope|list-bindings`
   - `device.resolve`（调用方传入有序 `scopeRefs[]` + `deviceKind`；先命中者胜；无内置组织树）
5. `deviceKind` 白名单：`TERMINAL` | `PRINTER` | `SCANNER` | `GATEWAY` | `OTHER`。
6. 可选 `credentialSecretRef` 经 `framework.secret.material` 校验属主；Gate 永不回显明文。

## 非目标

- 心跳 / 在线态 → 见 ADR-0102
- 远程指令受理账本 → 见 ADR-0103（执行仍在边缘/App）
- OTA、厂商 SDK（MQTT/BLE/驱动）
- 嵌入组织目录或与其它插件 JAR 硬依赖
  （`fw_node_relation` 物化见 ADR-0104 / ADR-0105）
- 任何业务 App 的配对 UX、门店运营规则

## 后果

App 只经 Gate 登记/绑定/解析设备材料；产品树与业务策略留在调用方。
