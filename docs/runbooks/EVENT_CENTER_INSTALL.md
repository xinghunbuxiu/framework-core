# 安装 Event Center

**规范文档随插件 JAR 发布（`META-INF/framework/README.md`，ADR-0069）**。
运行时：安装后经 Gate `plugin.docs.list` / `plugin.docs.get` 读取。


可信一等插件 `io.framework.event` 贡献：

- `APP.io.framework.event/CATALOG`

Actions：

- `event.type.list` / `event.type.get`
- `event.publish` / `event.outbox.get`（持久 outbox；ADR-0035）
- `event.subscription.create|get|list|update|disable`（精确类型匹配；ADR-0042/0083）
- `event.delivery.list`（进程内 fan-out 账本；`consumerRef` 方案见 ADR-0068）

安装后向插件 grant Host SPI `framework.event.outbox` / `1.0.0`。
可选总线：`framework.event.bus.mode=noop|kafka`（ADR-0040）。

`consumerRef` 方案（ADR-0068/0070）：`noop:` / 不透明串 → DELIVERED；`log:` → Host 日志 +
DELIVERED；`gate:<actionId>` → 进程内 Gate 调用，使用 Host Client Credentials
（`framework.gate.service-invoke.client-id` / `client-secret`，不支持旧事件专属配置别名）。Payload JSON 须匹配目标
action 输入 schema。凭证未配置或调用失败 → 投递 `FAILED`
（outbox 仍完成 fan-out）。

## 打包

```sh
sh scripts/build-event-plugin.sh /path/to/release-root
```

## 预创建 NodeType

`core.node-type.create`，namespace `APP.io.framework.event`，code `CATALOG`。

## 安装

经 `SYS/PLUGIN`（`plugin.installation.install`），`pluginId=io.framework.event`。

参见 ADR-0030/0035/0040/0042/0068/0083。
