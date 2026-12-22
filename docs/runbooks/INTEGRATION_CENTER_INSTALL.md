# 安装 Integration Center

**规范文档随插件 JAR 发布（`META-INF/framework/README.md`，ADR-0069）**。
运行时：安装后经 Gate `plugin.docs.list` / `plugin.docs.get` 读取。


可信一等插件 `io.framework.integration` 在安装时贡献 Host Nodes：

- `APP.io.framework.integration/CONNECTOR`
- `APP.io.framework.integration/CONNECTION`

## 1. 打包发布制品

```sh
sh scripts/build-integration-plugin.sh /path/to/release-root
```

在 release root 下产出 JAR 与相邻 `.sha256` sidecar。

## 2. Core 配置

启用插件运行时并指向 release root（示例）：

```properties
framework.plugin.enabled=true
framework.plugin.staging-root=/var/framework/plugin-staging
framework.plugin.artifact-store-root=/var/framework/plugin-artifacts
framework.plugin.release-root=/var/framework/plugin-releases
framework.plugin.framework-api-version=0.1.0-SNAPSHOT
```

Core 默认提供仅供应配置的 `PluginContextFactory`。声明的
`requiredServices` 经持久 grant（`ManifestBoundPluginContext`）解析。插件 ACTIVE 后，
Host 注册 `framework.integration.connection`；管理员须再经 `SYS/PLUGIN` grant
`framework.secret.material` 与 `framework.integration.connection`，CONNECTION 的
mutate/invoke 才会可用。

`integration.connection.invoke`（ADR-0034）要求 ACTIVE 的 `http.rest` 连接，其
`secretRef` 明文为 JSON
`{"baseUrl":"https://...","authorizationHeader":"...optional"}`。
Gate 响应从不回显凭证材料。

`integration.connection.webhook.accept|get|list-accepted`（ADR-0107/0108/0116/0117/0151）将入站
回调写入 ACCEPTED 账本。`eventId`/`payload`/`enqueueSync` 必填，不自动生成 id。
`enqueueSync=true` 时须带 `resourceType`，并须已有 Sync mapping；与 webhook **同 id** 原子写入 INBOUND Sync（ADR-0122）。
若 Secret JSON 含 `webhookHmacSecret`，accept 须带 `signature`（HMAC-SHA256 hex 或
`sha256=<hex>`），验签失败不落库；可选 `timestampEpochSeconds`（±300s）。重复 `eventId`
返回 `duplicate=true` 软 ACK，不二次 fan-out。list 的 `limit`（1–200）必填。插件 ACTIVE 时 Host
LOCAL runner 将 ACCEPTED→COMPLETED（失败则 FAILED）。
`integration.connection.sync.resource.create|update|delete|get|list`（ADR-0118/0119/0123）按
`connectionId + resourceType` 登记 HTTP `method`/`path`/`headers`/`query`（均必填；无额外头/查询传 `{}`）。
OUTBOUND 经 `sync.execute` 远程调用（须同时有 mapping，ADR-0120）；INBOUND 由 LOCAL
runner 完成并应用 mapping `response` 规则（ADR-0121；缺 mapping → FAILED）。
`connection.delete` 在仍有 ACCEPTED webhook/Sync 时拒绝（ADR-0124）；可用
`webhook.fail` / `sync.fail`（ADR-0125）放弃账本。mapping/resource delete 在该
`resourceType` 仍有 ACCEPTED Sync 时拒绝（ADR-0126）。完整流程见
`INTEGRATION_THIRD_PARTY_FLOW.md`。

`integration.connection.sync.accept|get|list-accepted`（ADR-0114）将 Sync 意图写入
ACCEPTED 账本。`jobId`/`direction`/`resourceType`/`request` 与 list 的 `limit` 均为必填，
不自动生成 id、不默认 limit。插件 ACTIVE 时 Host LOCAL runner（ADR-0115/0121）将
INBOUND ACCEPTED→COMPLETED（写入 responseJson；失败则 FAILED）。

需要 SERVICE App 调用的隔离测试宿主可设置
`FRAMEWORK_AUTH_APP_MANIFEST_SANDBOX_ENABLED=true`（ADR-0110；切勿用于生产）。无
`AppManifestResolver` 时，App 请求 fail closed，返回 `APP_MANIFEST_RESOLVER_UNAVAILABLE`。

## 3. 预创建 NodeTypes

以平台管理员身份，对下列字段各调用一次 `core.node-type.create`：

| Field | CONNECTOR | CONNECTION |
| --- | --- | --- |
| namespace | `APP.io.framework.integration` | same |
| code | `CONNECTOR` | `CONNECTION` |
| name | `Integration Connector Catalog` | `Integration Connection Catalog` |
| attributesSchema / relationRules / lifecycleRules / parentRules | required Gate objects | same |

Owner 由该 action 绑定到平台根。

## 4. 经 SYS/PLUGIN 安装

1. `plugin.installation.releases.list` — 确认 `io.framework.integration` / `0.1.0-SNAPSHOT`
2. `plugin.installation.install`，传入 `pluginId` + `pluginVersion`
3. `GET /gate/catalog`（SERVICE）— 确认：
   - `integration.connector.list` / `integration.connector.get`
   - `integration.connection.list` / `integration.connection.get`
4. 向调用方 App grant 上述 actions（`auth.app-action-request.submit` + 管理员
   `auth.app-action-request.review` APPROVED），再经 Gate 调用

CONNECTION 支持 list/get/create/update/delete。Create 需要同一 `ownerAppCode` 拥有的
Secret Center 句柄（`SYS/SECRET`）。响应仅暴露不透明 `secretRef` —
从不暴露 secret material — 且不执行外部 I/O（ADR-0029）。

生命周期 actions：

- 禁用：`plugin.runtime.disable`（pluginId + expectedRevision）
- 清理重试：`plugin.runtime.cleanup.retry`
- 卸载：`plugin.installation.uninstall`（要求 DISABLED/FAILED/UNINSTALLING）
- 启用：`plugin.runtime.enable`

卸载后，同一 `pluginId` 可再次经 Gate 安装：Core 会 restage
`UNINSTALLING` 审计行、重新绑定已释放的贡献，并将归档 Nodes 恢复为
`PENDING` 再发布。先前 JAR digest 在 artifact store 中保持不可变。

禁用/卸载仍走 `SYS/PLUGIN` 生命周期 actions。
