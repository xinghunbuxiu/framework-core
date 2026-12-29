# <Display Name> (`<pluginId>`)

人工安装/使用说明。规范副本随插件 JAR 发布（ADR-0069；正文简体中文 ADR-0084）。
编写约定：`docs/PLUGIN_AUTHORING.md`。

## 目的

<一句话说明用途>

## 非目标

<本插件刻意不做的事>

## 构建

```bash
./scripts/build-<name>-plugin.sh
```

将 JAR + `.sha256` 放入 `framework.plugin.release-root`。

## 节点类型

贡献类型必须归 APP.<pluginId>；复杂 schema 随插件迁移声明，未声明类型由通用安装流程创建最小定义。

## 服务

ACTIVE 后，管理员对 `plugin.json` 中 `requiredServices` 声明的服务执行 grant。

## Gate 动作

列出 `plugin.json` 中的每个 action id（一行一个）。Schemas 在 `plugin.json` 中。
运行时发现：`GET /gate/catalog`。打包文档经 Gate：`plugin.docs.list|get`。

## 组合约定

调用方经 Gate 调用并传入不透明上下文。跨插件协作只消费公开 API，不依赖对方实现。

## 验收

本机 PostgreSQL 可用时：`<Name>HostInstallPostgresTest`。
