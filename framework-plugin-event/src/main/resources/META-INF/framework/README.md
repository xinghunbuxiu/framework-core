# Event (`io.framework.event`)

面向人类的安装/使用说明。权威副本随插件 JAR 一并打包（ADR-0069；正文简体中文 ADR-0084）。
编写指南：`docs/PLUGIN_AUTHORING.md`。模板：`docs/templates/PLUGIN_*.md`。

## 目的

Framework 一等能力插件 `io.framework.event`。

## 非目标

第三方引擎、将产品树嵌入本插件核心行，以及将其他插件实现打入本插件。

## 构建

```bash
./scripts/build-event-plugin.sh
```

将 JAR 与 `.sha256` 放到 `framework.plugin.release-root` 下。

## 节点类型

安装前需预先创建：

- `APP.io.framework.event/CATALOG`

## 服务

进入 ACTIVE 后，由管理员授予：

- `framework.event.outbox` / `1.0.0`

## Gate 动作

- `event.delivery.list`
- `event.outbox.get`
- `event.outbox.list-failed`
- `event.outbox.replay`
- `event.publish`
- `event.subscription.create`
- `event.subscription.disable`
- `event.subscription.get`
- `event.subscription.list`
- `event.subscription.update`
- `event.type.get`
- `event.type.list`
- `event.type.register`

Schema：本包 `plugin.json`。运行时目录：`GET /gate/catalog`。
打包文档（已安装产物）：Gate `plugin.docs.list` / `plugin.docs.get`。

## 组合约定

通过 Gate 或已授权的公开服务调用；传递不透明调用方上下文（ADR-0038）。
不导入其他插件实现或跨表访问；确需公开 API 编译依赖时使用 optional，排除全部传递依赖，
制品只包含精确 API 子树，不包含对方实现、配置或迁移。

`consumerRef` `gate:<actionId>`（ADR-0070）：平台设置
`framework.gate.service-invoke.client-id` / `client-secret`；不支持旧配置别名。事件载荷必须是
匹配目标动作输入的 JSON 对象。投递 SERVICE 必须被授予该动作。

## 验收

本地可用 PostgreSQL 时，参见对应的 `*HostInstallPostgresTest`。
