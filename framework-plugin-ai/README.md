# framework-plugin-ai：AI 模型与调用插件

## 职责与边界

拥有模型配置、调用接纳、结果查询与完成 runner，公开 AiModelAccess。
提供方配置、调用状态和数据模型由插件交付，不将产品知识树或特定模型业务写入核心。
本地 Provider 用于本地行为验证，不能据此宣称已接通任意外部模型。

## 源码与数据

公开 API 位于 `src/main/java/io/framework/api/ai/`，
Provider 和 internal 位于 `io.framework.ai`。
自有表为 `fw_plugin_ai_*`；迁移位于 `META-INF/framework/db/io.framework.ai/`。
模型、调用和后台写回保持可信 AppScope 的 owner；敏感输入、密钥和完整认证请求不得输出到日志。

## 构建与使用

仓库根目录运行 `mvn -pl framework-plugin-ai -am verify`；
`sh scripts/build-ai-plugin.sh` 生成安装 JAR 与 sidecar。
按通用制品流程安装并授权，通过 Gate 管理模型和接纳调用，动作 Schema 以随包 plugin.json 为准。
外部提供方需要具体适配、配置与独立业务验收。

## 验证与文档

本模块覆盖 LocalAiProvider、完成 runner 和 Provider；真实制品、数据库和 App 隔离在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装与动作说明](src/main/resources/META-INF/framework/README.md)
- [插件编写指南](../docs/PLUGIN_AUTHORING.md)
