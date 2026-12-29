# 公司独立插件模板

交付一个插件 JAR，全部业务内容属于该 JAR。依赖平台 framework-api；实现需要的 Spring/jOOQ 为 provided。

1. 实现 FrameworkPluginProvider；contribute() 与 plugin.json 的 Node/actions 一致。
2. 有状态插件用 runtimeConfiguration() 返回自己的私有配置，仅扫描本插件内部包。
3. 配置声明 PluginServiceExport；公开业务接口/DTO 与实现一同打包。可选 PluginLifecycle hook 必须幂等且可补偿。
4. 自有表与 NodeType 放 META-INF/framework/db/<pluginId>/V1__initial_schema.sql；后续迁移只前向增加。
5. 后台任务实现 PluginWorker，激活后启动，停用时排空；私有 SQL 坚持 owner 隔离。
6. 打包 plugin.json、中文 README/AI_CONTRACT、恰好一个 provider 声明及 SHA-256 sidecar。
7. 通过受控制品安装流程交付；管理员授权后开放 Gate。新增插件不改核心，也不要求单独 contract/host 库。
8. 提供 CODE_BASELINE.md，并验证裸 Core、安装、停启、恢复、迁移失败重试及 App 隔离。

API 是普通业务接口，不是单独部署单元；只有明确的跨插件协作才消费对方公开接口，禁止依赖其实现。
