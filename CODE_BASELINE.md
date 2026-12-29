---
document_type: repository_code_baseline
schema_version: 1
status: active
---

# 仓库代码基线

平台 API → 平台内核 → 启动装配。业务插件经独立 JAR 安装，不属于核心构建依赖。
每个插件自己拥有 API、实现、持久化、后台任务和迁移，不要求另建接口库或宿主库。
认证实现是独立的必需启动插件；核心只消费通用身份校验接口。
核心新库没有认证表和业务表；历史业务迁移仅保留为旧库升级归档。验收模块的插件依赖全部为 test scope。
AI 入口为 AGENTS.md；规范与机器规则在 docs/engineering。

- [framework-api](framework-api/CODE_BASELINE.md)
- [framework-schema-history](framework-schema-history/CODE_BASELINE.md)
- [framework-persistence](framework-persistence/CODE_BASELINE.md)
- [framework-plugin-auth](framework-plugin-auth/CODE_BASELINE.md)
- [framework-kernel](framework-kernel/CODE_BASELINE.md)
- [framework-test-plugin](framework-test-plugin/CODE_BASELINE.md)
- [framework-plugin-integration](framework-plugin-integration/CODE_BASELINE.md)
- [framework-plugin-organization](framework-plugin-organization/CODE_BASELINE.md)
- [framework-plugin-payment](framework-plugin-payment/CODE_BASELINE.md)
- [framework-plugin-storage](framework-plugin-storage/CODE_BASELINE.md)
- [framework-plugin-event](framework-plugin-event/CODE_BASELINE.md)
- [framework-plugin-scheduler](framework-plugin-scheduler/CODE_BASELINE.md)
- [framework-plugin-messaging](framework-plugin-messaging/CODE_BASELINE.md)
- [framework-plugin-workflow](framework-plugin-workflow/CODE_BASELINE.md)
- [framework-plugin-search](framework-plugin-search/CODE_BASELINE.md)
- [framework-plugin-reporting](framework-plugin-reporting/CODE_BASELINE.md)
- [framework-plugin-ai](framework-plugin-ai/CODE_BASELINE.md)
- [framework-plugin-device](framework-plugin-device/CODE_BASELINE.md)
- [framework-core](framework-core/CODE_BASELINE.md)
- [framework-acceptance-tests](framework-acceptance-tests/CODE_BASELINE.md)
- [framework-mcp](framework-mcp/CODE_BASELINE.md)
- [framework-test-console](framework-test-console/CODE_BASELINE.md)
