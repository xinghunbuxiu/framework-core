# AI 合约 — Reporting

变更 `io.framework.reporting` 时，AI/工程师的强制交接文档。

## 目的

拥有 `io.framework.reporting` 的 Gate 表面与 Host 存储（如有），不与其他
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
- Gate Action 授权 ≠ DataScope：`reporting.export.accept` 在 `params.unitId` 存在时须
  `framework.organization.directory.resolveAllowed`（ADR-0140）；无 unitId 不强制组织插件

## 禁止模式

- 编译依赖另一个 `framework-plugin-*`
- 无打包文档即发货（扫描器拒绝）
- 变更 Gate 动作却未在同一次变更中同步 ADR + 测试 + 文档

## Gate 动作（当前）

- `reporting.export.accept`（`params.unitId` DataScope ADR-0140；`persistStorage`/`downloadPresignSeconds` ADR-0144/0154；ADR-0161 在 accept 时用 CallerApp 覆盖写入 `params.ownerAppCode`，异步落盘不得信任客户端伪造）
- `reporting.export.get` / `reporting.export.cancel`：须 CallerApp，且仅当 params 戳记 `ownerAppCode` 匹配时可见/可取消（错主或无戳记 → missing / not found）
- `reporting.export.cancel`（ACCEPTED→FAILED CANCELLED，ADR-0154）
- `reporting.export.get`
- `reporting.report.create`
- `reporting.report.disable`
- `reporting.report.get`
- `reporting.report.list`
- `reporting.report.update`

## 测试策略

Provider 单元测试；HostInstall Postgres 冒烟；有 runner 时补充 runner 单元测试。

## 相关

ADR-0049/0055/0062/0081/0069/0135/0140；`docs/PLUGIN_AUTHORING.md`；`docs/templates/PLUGIN_*.md`
