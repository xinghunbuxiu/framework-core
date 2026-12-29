# AI 合约 — Device

变更 `io.framework.device` 时，AI/工程师的强制交接文档。

## 目的

拥有通用设备登记 Gate 表面与 Host 存储，不与其他插件 JAR 耦合，也不把业务 App
设备运营流程塞进本插件。

## 职责

- `plugin.json` 中声明的 Node 贡献与动作
- 打包的 `README.md` / `AI_CONTRACT.md` 与 Gate 表面保持同步
- ACTIVE 门控 Host SPI `framework.device.registry`

## 非职责

Gate/Auth 引擎、Secret 明文产品 API、组织目录、支付/消息等领域、OTA/心跳/指令、App 业务流程。

## 架构

- framework-api 仅平台通用 SPI；业务接口、实现、配置、执行器和迁移同属本插件 JAR。
- 新插件不修改 api/kernel/core，不要求配套 host/contract 库；变更先读本模块 CODE_BASELINE.md。
- 本插件内部包：DeviceRegistryService 与自有 Flyway 迁移。
- 本模块：`FrameworkPluginProvider` + 打包文档

## 领域与安全

- `deviceKind` 白名单：TERMINAL|PRINTER|SCANNER|GATEWAY|OTHER
- `requiredServices` 表示需求，不是授权
- revision 防护；属主插件未激活时失败关闭
- 不透明 `scopeRefs` 组合（ADR-0038）；resolve 无内置组织树

## 禁止模式

- 编译依赖另一个 `framework-plugin-*`
- 嵌入组织/门店产品树
- 无打包文档即发货
- 变更 Gate 动作却未同步 ADR + 测试 + 文档

## Gate 动作（当前）

- `device.bind-node` / `device.clear-node`
- `device.bind-scope` / `device.unbind-scope` / `device.list-bindings`
- `device.reify-scope` / `device.materialize-relation`（ADR-0104/0105；reify 自动物化）
- `device.create` / `device.update` / `device.disable` / `device.get` / `device.list`
- `device.heartbeat`（不递增 revision）
- `device.command.accept|get|list-accepted|complete|fail`（Runner：ACCEPTED→DISPATCHED→COMPLETED/FAILED + 超时，ADR-0156；非 local BLOCKED）
- `device.resolve`

## 测试策略

Provider 单元测试；后续可补 HostInstall Postgres 冒烟。
