# framework-plugin-integration：集成中心插件

## 职责与边界

拥有连接器目录、连接配置、HTTP 调用、Webhook 接纳、同步资源/映射与执行。
公开 API、DTO、SyncFieldMapper、实现和表均随本插件交付，不属于 framework-api 或内核。
仅通过平台端口获取 Secret；连接器目录由本插件拥有，不在核心维护业务 provider 清单。

## 源码与数据

`src/main/java/io/framework/api/integration/` 是公开 API；
`io.framework.integration.IntegrationCenterPluginProvider` 声明入口，internal 保存运行时实现。
自有表为 `fw_plugin_integration_*`；迁移位于 `META-INF/framework/db/io.framework.integration/`。
连接、Webhook、同步和后台写回均保留 App 属主。外呼检查 URL、重定向及读取上限，日志不能泄露凭据。

IntegrationConnectionService 是公开门面；ConnectionStore、WebhookService、SyncJobService、
SyncTemplateService 分别拥有连接目录、Webhook 账本、同步状态和模板映射。
Webhook 与入站同步的 fan-out 仍在一个事务内完成，不允许部分接纳。

## 构建与使用

IntegrationSyncHandlers 负责同步目录动作和出站执行；连接、Webhook、任务和模板的
持久化由各自内部服务负责，Webhook 与入站任务受理仍共同提交。

仓库根目录运行 `mvn -pl framework-plugin-integration -am verify`；
`sh scripts/build-integration-plugin.sh` 产出 JAR 与校验 sidecar。
经平台制品安装流程安装，并为声明的服务授予精确版本权限；不会自动获得 Secret 读取权限。
动作与输入输出以随包 plugin.json 和运行时 Gate catalog 为准。

## 验证与文档

本模块测试覆盖字段映射、外呼限制、连接器与同步/回调 runner；
真实安装、数据库与跨 App 隔离在 framework-acceptance-tests，完整套件需要 Docker。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装与动作说明](src/main/resources/META-INF/framework/README.md)
- [插件编写指南](../docs/PLUGIN_AUTHORING.md)
