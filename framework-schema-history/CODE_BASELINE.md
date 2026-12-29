---
document_type: module_code_baseline
schema_version: 1
module: framework-schema-history
role: schema-history
status: active
allowed_internal_dependencies: []
standards: ../docs/engineering/CODE_STANDARDS.md
---

# framework-schema-history 代码基线

## 职责与扩展入口

新库平台迁移与冻结的历史升级链；通过 lineage 区分，保持旧库 checksum。
db/platform-migration 是新库链，不含凭据、会话、OAuth 表；认证插件负责 fw_auth_*。
既有 core/legacy 两条链保持原文件，追加 V131 发布 fw_identity_state 的只读/行锁投影。
业务能力通过安装独立插件 JAR 扩展，不加入本模块源码或生产依赖。

## 依赖与边界

内部依赖：无。
插件禁止 import io.framework.core 或其他插件实现；自己的实现允许使用 Spring/jOOQ。
可选插件编译依赖只打包对方公开 API，不夹带其 provider、实现、配置、迁移或元数据。
新插件不要求配套 host/contract 库，也不修改核心 POM 或 Bean 扫描。

## 数据与生命周期不变量

私有数据查询、分页、关联、更新、删除和后台写回均保留可信 AppScope 的 owner。
Secret 明文按 owner 原子解析。共享数据必须明确声明，不能擅自取消 owner。
插件是公司可信同进程代码，子容器不是恶意代码沙箱。导出声明不等于授权：外部消费需 Manifest、精确版本和持久授权。
后台执行器实现 PluginWorker；停止接纳并排空 Gate/后台工作后才注销导出和卸载。失败清理保留句柄可重试。

## 兼容与迁移

保留既有 action/serviceId/版本及数据语义；接口变化同步精确版本与调用方测试。
历史 Flyway 不改写。插件 V1 是 V129 的结构快照，不含用户数据；旧库完整升级且所有声明表存在时才接管为 V1，部分结构拒绝。
新迁移归所属插件；卸载保留业务数据。平台新库/历史库迁移链通过 fw_core_schema_lineage 区分；后续平台迁移在两条链保持一致。

## 验证

mvn -pl framework-schema-history -am verify；组合行为在 framework-acceptance-tests。
运行规范门禁及 git diff --check；未执行的数据库和并发测试不能宣称通过。
