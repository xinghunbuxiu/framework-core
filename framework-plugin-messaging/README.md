# framework-plugin-messaging：消息插件

## 职责与边界

拥有消息渠道、发送、回执、收件箱和失败重放，公开 MessagingChannelAccess。
消息投递实现与 runner 属于插件，不提供登录身份或平台授权来源。
短信/邮件渠道能力不等于认证插件已经实现短信/邮箱登录，登录证明仍需独立校验。

## 源码与数据

公开 API 位于 `src/main/java/io/framework/api/messaging/`，
Provider 和 internal 位于 `io.framework.messaging`。
自有表为 `fw_plugin_messaging_*`；迁移位于 `META-INF/framework/db/io.framework.messaging/`。
渠道、消息、回执和异步写回必须保留 App 属主，重放不跨 App 获取渠道配置。

## 构建与使用

仓库根目录运行 `mvn -pl framework-plugin-messaging -am verify`；
`sh scripts/build-messaging-plugin.sh` 生成安装 JAR 与 sidecar。
通过制品安装与授权启用；具体渠道配置与动作输入以随包说明和 plugin.json 为准。
本地投递测试不能代替真实外部服务的发送验收。

## 验证与文档

本模块验证 Provider、默认投递提供方和 runner；数据库、消息重试与 App 隔离在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装与动作说明](src/main/resources/META-INF/framework/README.md)
- [认证插件](../framework-plugin-auth/README.md)
