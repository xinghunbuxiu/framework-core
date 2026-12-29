# AI 合约 — Organization

变更 `io.framework.organization` 时，AI/工程师的强制交接文档。

## 目的

拥有 `io.framework.organization` 的 Gate 表面与 Host 存储（如有），不与其他
插件 JAR 耦合，也不随意扩展 Core 产品 API。

## 职责

- `plugin.json` 中声明的 Node 贡献与动作
- 打包的 `README.md` / `AI_CONTRACT.md` 与 Gate 表面保持同步
- 适用时的 ACTIVE 门控 Host SPI / LOCAL runners

## 非职责

Gate/Auth 引擎、Secret 明文产品 API、其他插件领域、App 业务流程。

## 架构

- framework-api 仅平台通用 SPI；业务接口、实现、配置、执行器和迁移同属本插件 JAR。
- 新插件不修改 api/kernel/core，不要求配套 host/contract 库；变更先读本模块 CODE_BASELINE.md。
- 本插件内部包：类型化持久化与后台任务；随本 JAR 安装和停用。
- 本模块：`FrameworkPluginProvider` + 打包文档

## 领域与安全

- `requiredServices` 表示需求，不是授权
- 带 revision 防护的变更；属主插件未激活时失败关闭
- 不透明组合上下文（ADR-0038）

## 禁止模式

- 编译依赖另一个 `framework-plugin-*`
- 无打包文档即发货（扫描器拒绝）
- 变更 Gate 动作却未在同一次变更中同步 ADR + 测试 + 文档

## Gate 动作（当前）

- `organization.datascope.get`
- `organization.datascope.resolve`
- `organization.datascope.set`
- `organization.member.bind`
- `organization.member.disable`
- `organization.member.get`
- `organization.member.list`
- `organization.unit.bind-node`
- `organization.unit.clear-node`
- `organization.unit.create`
- `organization.unit.disable`
- `organization.unit.get`
- `organization.unit.list`
- `organization.unit.materialize-parent-relation`（修复/重物化；bind-node 两端就绪时已自动物化，ADR-0106）
- `organization.unit.update`

## 测试策略

Provider 单元测试；HostInstall Postgres 冒烟；有 runner 时补充 runner 单元测试。

## 相关

ADR-0032/0044/0045/0073/0074/0069；`docs/PLUGIN_AUTHORING.md`；`docs/templates/PLUGIN_*.md`
