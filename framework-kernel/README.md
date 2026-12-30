# framework-kernel：平台内核

## 职责与边界

实现 Node 与关系、Gate 调度和授权、App 注册与隔离、Secret、审计及通用插件生命周期。
依赖 framework-api 和 framework-persistence；认证通过平台端口调用外部启动插件。
不持有密码、会话、OAuth 或业务插件实现；新增业务插件不改本模块的依赖、扫描或源码。
本库不是启动应用，运行入口在 framework-core。

## 源码入口

实现位于 `src/main/java/io/framework/core/`：

| 目录 | 职责 |
| --- | --- |
| node | Node/NodeType/关系、平台引导和生命周期 |
| gate | 身份校验入口、动作调度、授权执行和调用排空 |
| authorization | 平台管理员、HUMAN 角色授权、App 动作申请/审批/撤销、Manifest 校验 |
| authorization/audit | 授权决定审计；不存密码或令牌 |
| authorization/role | 角色成员与动作授权；不负责登录 |
| app | 从可信身份与平台关系解析调用 App |
| plugin | 制品校验、安装恢复、服务授权、启停卸载、启动插件初始化 |
| secret | 按属主解析和保护密钥材料 |
| database | 选择平台数据库迁移线路 |
| observability | 请求关联与运行事件 |

认证插件回答“你是谁”；authorization 回答“你能否操作指定目标和动作”。
平台授权与 App 隔离是 Gate 必须执行的边界，不随登录方式插件卸载。
业务资源内的数据范围仍由所属插件根据可信 AppScope 校验。
普通 App 可经 HUMAN-only Gate 动作 `auth.human.authorization-context` 读取当前有效角色ID与
管理员事实；空输入且只返回本人，不能用它替代 Framework 精确 action grant 或业务资源校验。
实现与验证边界见 [ADR-0178](../docs/adr/0178-human-authorization-facts.md)。
关系变更的事务入口、规则与不变量锁、查询、审计分别由 NodeRelationService、
NodeRelationRules、NodeRelationQueries 和 NodeRelationAuditService 负责。
PluginRuntimeCleanup 在运行时协调器持有的同一锁下处理排空和失败重试。
现有 `auth.*` Gate 动作前缀不能用于判断 Java 实现归属；以实际职责为准。

## 关系规则

唯一运行时资源为
[node-relation-rules.schema.json](src/main/resources/schemas/node-relation-rules.schema.json)。
只接受 `schemaVersion: 2`，关系规则必须显式声明 `declarerPolicy`；不保留旧版 Schema 或降级入口。
这里的数据版本标记不代表同时维护两套实现。历史迁移 SQL 保持原文。

## 构建与验证

仓库根目录执行 `mvn -pl framework-kernel -am verify`。
关系校验、授权和真实插件安装测试位于 framework-acceptance-tests；组合验证使用
`mvn -pl framework-core,framework-acceptance-tests -am clean verify`。
PostgreSQL 默认使用 Docker，也可用 `-Dframework.test.local-postgres=true` 显式选择独立本机测试库；
MinIO 用例仍需 Docker，不能把环境跳过计为通过。

## 文档

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [架构基线](../docs/ARCHITECTURE_BASELINE.md)
- [关系契约与并发](../docs/adr/0006-node-relation-contracts-and-concurrency.md)
