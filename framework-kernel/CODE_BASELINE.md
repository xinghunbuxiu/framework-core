---
document_type: module_code_baseline
schema_version: 1
module: framework-kernel
role: kernel
status: active
allowed_internal_dependencies: ["framework-api", "framework-persistence"]
standards: ../docs/engineering/CODE_STANDARDS.md
---

# framework-kernel 代码基线

## 职责与扩展入口

Node、Gate、授权审计、App 注册、Secret 和通用插件运行时。
认证实现不属于内核；Gate 只依赖身份验证端口，必需端口缺失时拒绝启动。
授权实现位于 core.authorization；系统 Gate 贡献由 SystemNodeRegistrar 聚合发布。
业务能力通过安装独立插件 JAR 扩展，不加入本模块源码或生产依赖。
关系规则只有 schemas/node-relation-rules.schema.json 一个运行时入口，要求 schemaVersion 2
和显式 declarerPolicy；不保留旧版 Schema、兼容入口或降级解析。

## 依赖与边界

内部依赖：framework-api, framework-persistence。
插件禁止 import io.framework.core 或其他插件实现；自己的实现允许使用 Spring/jOOQ。
可选插件编译依赖只打包对方公开 API，不夹带其 provider、实现、配置、迁移或元数据。
新插件不要求配套 host/contract 库，也不修改核心 POM 或 Bean 扫描。

## 数据与生命周期不变量

私有数据查询、分页、关联、更新、删除和后台写回均保留可信 AppScope 的 owner。
Secret 明文按 owner 原子解析。共享数据必须明确声明，不能擅自取消 owner。
插件是公司可信同进程代码，子容器不是恶意代码沙箱。导出声明不等于授权：外部消费需 Manifest、精确版本和持久授权。
后台执行器实现 PluginWorker；停止接纳并排空 Gate/后台工作后才注销导出和卸载。失败清理保留句柄可重试。
首次管理员引导的 ApplicationRunner.run 入口必须由事务代理覆盖；身份、凭据、管理员关系和完成标记整体提交或回滚。

## 兼容与迁移

保留既有 action/serviceId/版本及数据语义；接口变化同步精确版本与调用方测试。
历史 Flyway 不改写。插件 V1 是 V129 的结构快照，不含用户数据；旧库完整升级且所有声明表存在时才接管为 V1，部分结构拒绝。
新迁移归所属插件；卸载保留业务数据。平台新库/历史库迁移链通过 fw_core_schema_lineage 区分；后续平台迁移在两条链保持一致。

## 验证

mvn -pl framework-kernel -am verify；组合行为在 framework-acceptance-tests。
运行规范门禁及 git diff --check；未执行的数据库和并发测试不能宣称通过。
