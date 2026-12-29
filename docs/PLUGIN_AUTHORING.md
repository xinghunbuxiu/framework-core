# 插件编写与验收约定

先读 engineering/CODE_STANDARDS.md 和本模块 CODE_BASELINE.md。
一个插件 JAR 完整拥有自己的 API、DTO、handler、实现、配置、持久化、后台任务和迁移。
不创建配套 host/contract 库，不修改 Core POM、源码或 Bean 扫描。业务 App 另读 APP_AUTHORING.md。

## 交付布局

- META-INF/framework/plugin.json：Node、actions、依赖与 requiredServices；声明不是授权。
- META-INF/framework/README.md 和 AI_CONTRACT.md：中文安装、授权、业务边界与测试说明。
- META-INF/services/io.framework.api.plugin.FrameworkPluginProvider：恰好一个 provider。
- META-INF/framework/db/<pluginId>/V1__initial_schema.sql：可选的自有业务表与 NodeType 定义；后续前向迁移留在本目录。
- 公开业务接口和 DTO：归本 JAR，不移入 framework-api；私有实现与配置置于 internal 包。
- .jar.sha256：制品校验；可信发布方与签名要求遵循制品管理流程。

## 实现

1. Provider 实现 FrameworkPluginProvider，runtimeConfiguration() 返回 JAR 内自己的 Spring 配置；无状态插件可返回空集。
2. 配置仅扫描本插件内部包；使用 PluginServiceExport 声明私有/共享服务、PluginLifecycle 声明可补偿贡献。
3. 插件可使用平台提供的 Spring、jOOQ、事务和公开端口，不 import io.framework.core；私有依赖打入自己的 JAR。
4. 跨插件编译依赖必须 optional，shade 仅包含其公开 API；不能夹带对方 provider、实现、配置或迁移。
5. handler 通过 PluginContext 消费声明并授权的服务。可信内部运行协作使用平台端口，不冒充外部授权。
6. 后台执行器实现 PluginWorker，激活事件后启动；停用停止接纳并等待任务完成，清理失败可重试。
7. 自有 SQL 所有私有查询、关联、分页、写回都带可信 AppScope owner；请求 owner 只能一致性检查。
8. 新模块在开发仓库登记构建和规范规则；这不增加 Core 对插件的生产依赖。独立外部公司插件也通过同一安装链路加载。

## 数据迁移与兼容

核心新库仅平台表。安装插件先执行本 JAR 的有界迁移，再初始化容器、Node 与 Gate。
贡献 NodeType 只能属于 APP.<pluginId>，可在插件 SQL 声明完整 schema；未显式声明的贡献使用平台最小空对象 schema。
平台不会覆盖已有自定义 NodeType，schema 不兼容时安装失败。
迁移历史表按 pluginId 派生，卸载保留数据。现有插件 V1 仅结构快照，不含用户数据；legacy-adoption.json
用于接管旧库，要求历史库完成 V129 升级且全部声明表已存在，部分结构拒绝自动接管。
保持已部署迁移 checksum；新变更只加前向迁移。

## 验收

运行规范门禁、插件单测、JAR 内容检查与 Maven verify。真实安装必须覆盖：
核心未安装无业务 Bean/表、安装创建自有 schema、停用与恢复、故障清理可重试、App A/B 同 ID 隔离、
跨类加载器公开 DTO 调用。数据库测试使用独立测试库；未执行的测试明确说明。

参见 templates/PLUGIN_EXTENSION.md 和 adr/0176-self-contained-plugin-runtime.md。

## 必需启动插件与登录扩展

认证实现属于 framework-plugin-auth，部署通过 LOADER_PATH 单独装载；不向核心添加依赖。
启动插件用 AutoConfiguration.imports、platform-plugin.json 和 StartupPluginDefinition 声明，迁移就绪后创建运行 Bean。
元数据用 static @Bean 或独立定义提供；核心统一添加迁移就绪依赖，插件无需重复编写 BeanFactory 后处理器。
普通 FrameworkPluginProvider 不适用于认证热卸载。系统动作通过 SystemNodeContribution 交给核心聚合，不能抢占已有 action。
登录方式实现认证插件拥有的 HumanLoginMethod 接口，作为公司启动扩展提供 Bean；密码也走同一接口。
通用登录入口为 POST /auth/human/login/{method}，验证码先提交消费，再验证证明并创建会话；保留原密码登录入口。
新增邮箱/短信/SSO 不修改核心；验证码送达实现尚需相应业务提供方，不能把扩展接口的存在描述成这些登录方式已经上线。
