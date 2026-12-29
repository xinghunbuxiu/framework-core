# Integration (`io.framework.integration`)

面向人类的安装/使用说明。权威副本随插件 JAR 一并打包（ADR-0069；正文简体中文 ADR-0084）。
编写指南：`docs/PLUGIN_AUTHORING.md`。模板：`docs/templates/PLUGIN_*.md`。

## 目的

Framework 一等能力插件 `io.framework.integration`。

## 非目标

第三方引擎、将产品树嵌入本插件核心行、将其他插件实现打入本插件，以及未声明的外部同步/投递引擎。

`http.rest` Secret JSON 可含可选 `webhookHmacSecret`（ADR-0108）；Gate 永不回显。

## 构建

```bash
./scripts/build-integration-plugin.sh
```

将 JAR 与 `.sha256` 放到 `framework.plugin.release-root` 下。

## 节点类型

安装前需预先创建：

- `APP.io.framework.integration/CONNECTOR`
- `APP.io.framework.integration/CONNECTION`

## 服务

进入 ACTIVE 后，由管理员授予：

- `framework.secret.material` / `1.0.0`
- `framework.integration.connection` / `1.0.0`
- `framework.integration.connector-catalog` / `1.0.0`（本插件拥有目录并在 ACTIVE 时贡献 `http.rest`；其它已授权插件可贡献类型，ADR-0160）

## Gate 动作

- `integration.connection.create`
- `integration.connection.delete`
- `integration.connection.get`
- `integration.connection.invoke`
- `integration.connection.list`
- `integration.connection.update`
- `integration.connection.webhook.accept`
- `integration.connection.webhook.get`
- `integration.connection.webhook.list-accepted`
- `integration.connection.webhook.fail`
- `integration.connection.sync.accept`
- `integration.connection.sync.get`
- `integration.connection.sync.list-accepted`
- `integration.connection.sync.fail`
- `integration.connection.sync.resource.create`
- `integration.connection.sync.resource.update`
- `integration.connection.sync.resource.delete`
- `integration.connection.sync.resource.get`
- `integration.connection.sync.resource.list`
- `integration.connection.sync.execute`
- `integration.connection.sync.mapping.create`
- `integration.connection.sync.mapping.update`
- `integration.connection.sync.mapping.delete`
- `integration.connection.sync.mapping.get`
- `integration.connection.sync.mapping.list`
- `integration.connector.get`
- `integration.connector.list`

Schema：本包 `plugin.json`。运行时目录：`GET /gate/catalog`。
打包文档（已安装产物）：Gate `plugin.docs.list` / `plugin.docs.get`。

## 组合约定

通过 Gate 或已授权的公开服务调用；传递不透明调用方上下文（ADR-0038）。
不导入其他插件实现或跨表访问；确需公开 API 编译依赖时使用 optional，排除全部传递依赖，
制品只包含精确 API 子树，不包含对方实现、配置或迁移。

## 验收

本地可用 PostgreSQL 时，参见对应的 `*HostInstallPostgresTest`。
