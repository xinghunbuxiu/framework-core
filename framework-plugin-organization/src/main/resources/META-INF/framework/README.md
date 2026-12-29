# Organization (`io.framework.organization`)

面向人类的安装/使用说明。权威副本随插件 JAR 一并打包（ADR-0069；正文简体中文 ADR-0084）。
编写指南：`docs/PLUGIN_AUTHORING.md`。模板：`docs/templates/PLUGIN_*.md`。

## 目的

Framework 一等能力插件 `io.framework.organization`。

## 非目标

第三方引擎、将产品树嵌入本插件核心行，以及将其他插件实现打入本插件。

## 构建

```bash
./scripts/build-organization-plugin.sh
```

将 JAR 与 `.sha256` 放到 `framework.plugin.release-root` 下。

## 节点类型

安装前需预先创建：

- `APP.io.framework.organization/DIRECTORY`

## 服务

进入 ACTIVE 后，由管理员授予：

- `framework.organization.directory` / `1.0.0`

## Gate 动作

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
- `organization.unit.materialize-parent-relation`
- `organization.unit.update`

Schema：本包 `plugin.json`。运行时目录：`GET /gate/catalog`。
打包文档（已安装产物）：Gate `plugin.docs.list` / `plugin.docs.get`。

## 组合约定

通过 Gate 或已授权的公开服务调用；传递不透明调用方上下文（ADR-0038）。
不导入其他插件实现或跨表访问；确需公开 API 编译依赖时使用 optional，排除全部传递依赖，
制品只包含精确 API 子树，不包含对方实现、配置或迁移。

`unitKind` 除 `MERCHANT` / `ORGANIZATION` / `STORE` 外，还包括
`CENTRAL_WAREHOUSE` / `CENTRAL_KITCHEN`（ADR-0073）。

可选父级 CONTAINS 物化（ADR-0074）：在父、子 UNIT Node 上绑定 `frameworkNodeId`，
`bind-node` 在两端 Node 就绪时自动物化；显式 `materialize-parent-relation` 仅修复。要求
UNIT 出向 `CONTAINS` → UNIT（`PLATFORM_ONLY`）。`clear-node` / `disable` 会撤销镜像。

## 验收

本地可用 PostgreSQL 时，参见对应的 `*HostInstallPostgresTest`。
