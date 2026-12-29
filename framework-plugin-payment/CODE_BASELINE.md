---
document_type: module_code_baseline
schema_version: 1
module: framework-plugin-payment
role: plugin
status: active
allowed_internal_dependencies: ["framework-api"]
standards: ../docs/engineering/CODE_STANDARDS.md
---

# framework-plugin-payment 代码基线

## 职责与扩展入口

payment 业务插件；API、DTO、handler、配置、持久化、后台任务和迁移由一个 JAR 完整交付。
公开 API 在 io.framework.api.payment，物理所有者是本插件，不回迁 base API。
账户、scope 绑定、订单、退款分别由所属 Store/Service 管理；PaymentChannelService
在外部调用前挂起调用方事务，结果由账本服务以短事务条件写回。
AlipayPrepayService / WechatPrepayService 构造预支付请求；各自 Protocol 类
负责既有协议编码、签名和传输，渠道支持类负责业务响应与状态解释。
实现与 Spring 配置位于 io.framework.payment.internal；Provider 用 runtimeConfiguration() 声明入口。
迁移位于 META-INF/framework/db/io.framework.payment/，随安装执行，独立迁移历史。
仅访问 fw_plugin_payment_* 自有表；跨插件协作只消费公开 API 或平台端口。

## 依赖与边界

内部编译依赖：framework-api。平台 API 为 provided；跨插件依赖仅 optional 公开 API，排除全部传递依赖。
不导入内核或外部插件实现，不跨表读取，不要求配套 host/contract 库。

## 数据与生命周期不变量

插件自有业务行以可信 AppScope 的 owner 为边界，查询、分页、关联与写回都保留 owner。
共享或跨 App 枚举仅限明确声明的内部任务，Gate 不接受请求字段充当身份。
Secret 按 owner 原子解析，明文不回显。后台任务由 PluginWorker 管理，停用先停止接纳并排空工作再释放导出。
公共服务通过平台授权入口获取和调用，缓存引用也受当前授权约束。
PaymentAccountService 是公开门面；AccountStore、ScopeBindingService、OrderService、RefundService 各自承担短事务。
PaymentChannelService 以 NOT_SUPPORTED 边界执行渠道调用；owner/status/revision 条件写回不得省略，远端异常保留可重试账本。

## 契约与迁移

新增源码只接受现行契约，不新增旧版别名或降级路径。迁移随所属插件 JAR 交付，使用独立历史表。
已提交 SQL 保留 checksum；旧表接管需满足本插件 metadata 声明的完整结构与升级条件。
卸载保留业务数据，不把插件模型、迁移或配置放回核心。

## 验证

`mvn -pl framework-plugin-payment -am verify`；跨模块验收显式包含 framework-core 和 framework-acceptance-tests。
`mvn validate` 检查统一 Java 格式、命名与复杂度；`mvn spotless:apply` 修正手写源码排版。
运行规范门禁及 git diff --check；记录未执行的数据库/并发测试，不能把跳过计为通过。
