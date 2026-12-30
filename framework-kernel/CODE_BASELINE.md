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
`HumanAuthorizationFactsReader` 从现有角色关系读取当前 HUMAN 有效角色；只读 Gate 贡献
`auth.human.authorization-context` 仅返回本人事实，不返回凭据或代替业务目标/action 授权，见 ADR-0178。
关系规则只有 schemas/node-relation-rules.schema.json 一个运行时入口，要求 schemaVersion 2
和显式 declarerPolicy；不保留旧版 Schema、兼容入口或降级解析。

## 依赖与边界

内部依赖：framework-api、framework-persistence。只实现平台通用行为，通过公开端口调用认证；不引用业务插件实现或 API。
安装插件不修改内核 POM、扫描范围或业务类型清单。

## 数据与生命周期不变量

Gate 绑定并恢复可信 AppScope，授权、Node 状态与 App 关系由平台强制校验。
服务引用获取及每次调用接纳都检查当前插件授权；撤销不影响其他消费者，已接纳调用可完成。
NodeRelationService 保留关系变更的事务入口；NodeRelationRules 拥有规则与不变量锁，
NodeRelationQueries 拥有查询与端点状态检查，NodeRelationAuditService 拥有审计和过期证据。
PluginRuntimeCoordinator 在同一个协调锁下调用 PluginRuntimeCleanup，二者共享运行句柄；
清理器不能另起生命周期或丢弃失败句柄。
插件生成代理类必须由目标实现的类加载器拥有；不能回退复用父容器中的同名代理。
停用排空 Gate、导出服务和 PluginWorker，清理失败保留句柄重试。
首次管理员 ApplicationRunner.run 由事务代理覆盖，身份、凭据、关系和完成标记整体提交或回滚。

## 契约与迁移

平台表迁移由 framework-schema-history 提供，选择 legacy、core、platform 三条线路之一；新增平台结构变化需覆盖对应线路。
历史 SQL 不改写；认证与业务插件迁移不进入平台新库线路。关系规则只有一个现行 Schema 入口。

## 验证

`mvn -pl framework-kernel -am verify`；跨模块验收显式包含 framework-core 和 framework-acceptance-tests。
`mvn validate` 检查统一 Java 格式、命名与复杂度；`mvn spotless:apply` 修正手写源码排版。
运行规范门禁及 git diff --check；记录未执行的数据库/并发测试，不能把跳过计为通过。
