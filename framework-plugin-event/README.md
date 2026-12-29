# framework-plugin-event：事件插件

## 职责与边界

管理事件类型、订阅、outbox、投递记录与重放，公开 EventOutboxAccess/EventBusPublisher。
持久事件和投递 runner 属于本插件，不在核心启动业务线程。
Gate 投递使用平台 ServiceActionInvoker；Kafka 等传输配置不反向成为内核依赖。

## 源码与数据

公开 API 位于 `src/main/java/io/framework/api/event/`，
Provider 和 internal 位于 `io.framework.event`。
自有表为 `fw_plugin_event_*`；迁移位于 `META-INF/framework/db/io.framework.event/`。
事件、订阅、认领及投递写回保留 App 属主和状态条件，失败可追踪，不吞异常伪装成功。
事件载荷不能承载明文凭据；重放不等于绕过当前动作授权。

## 构建与使用

仓库根目录运行 `mvn -pl framework-plugin-event -am verify`；
`sh scripts/build-event-plugin.sh` 生成安装 JAR 与 sidecar。
安装并授予声明的服务权限。使用 `gate:<actionId>` 投递时，平台配置
`framework.gate.service-invoke.client-id`/`client-secret`，SERVICE 仍须有目标动作授权。
不支持旧 `framework.event.gate-invoke.*` 配置别名。

## 验证与文档

本模块验证 consumerRef、Provider 和投递 runner；真实安装、outbox、并发认领与隔离在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装与动作说明](src/main/resources/META-INF/framework/README.md)
- [插件编写指南](../docs/PLUGIN_AUTHORING.md)
