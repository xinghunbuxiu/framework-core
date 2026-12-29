# Storage (`io.framework.storage`)

面向人类的安装/使用说明。权威副本随插件 JAR 一并打包（ADR-0069；正文简体中文 ADR-0084）。
编写指南：`docs/PLUGIN_AUTHORING.md`。模板：`docs/templates/PLUGIN_*.md`。

## 目的

Framework 一等能力插件 `io.framework.storage`。

## 非目标

第三方引擎、将产品树嵌入本插件核心行，以及将其他插件实现打入本插件。

## 构建

```bash
./scripts/build-storage-plugin.sh
```

将 JAR 与 `.sha256` 放到 `framework.plugin.release-root` 下。

## 节点类型

安装前需预先创建：

- `APP.io.framework.storage/OBJECT`
- `APP.io.framework.storage/PROVIDER`

## 服务

进入 ACTIVE 后，由管理员授予：

- `framework.secret.material` / `1.0.0`
- `framework.storage.object` / `1.0.0`
- 本插件在 ACTIVE 时向已授权的 Integration Connector 目录贡献 `s3.compatible`（LOCAL 不进集成中心，ADR-0160）
- `framework.integration.connection-lookup` / `1.0.0`（S3 PROVIDER 优先 `connectionId`；遗留 `credentialSecretRef` 仍可用）

## Gate 动作

- `storage.object.confirm-presign-put`
- `storage.object.disable`
- `storage.object.get`
- `storage.object.list`
- `storage.object.presign-get`
- `storage.object.presign-put`
- `storage.object.put`
- `storage.provider.create`
- `storage.provider.disable`
- `storage.provider.get`
- `storage.provider.list`
- `storage.provider.set-default`
- `storage.provider.update`

Schema：本包 `plugin.json`。运行时目录：`GET /gate/catalog`。
打包文档（已安装产物）：Gate `plugin.docs.list` / `plugin.docs.get`。

## 组合约定

通过 Gate 或已授权的公开服务调用；传递不透明调用方上下文（ADR-0038）。
不导入其他插件实现或跨表访问；确需公开 API 编译依赖时使用 optional，排除全部传递依赖，
制品只包含精确 API 子树，不包含对方实现、配置或迁移。

## 验收

本地可用 PostgreSQL 时，参见对应的 `*HostInstallPostgresTest`。
