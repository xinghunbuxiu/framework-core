# ADR-0178：当前人员授权事实的只读入口

- 状态：已实现并通过验证
- 依据：ADR-0005、0008、0173、0177；独立 App 的人员会话读取只返回身份，不能证明平台管理员或角色成员身份。

## 边界与合同

新增 HUMAN-only Gate 动作 `auth.human.authorization-context`，空封闭输入，只读取 Gate 已验证的当前 HUMAN。输出为 `humanNodeId`、`platformAdministrator`、`roleIds`，不接受请求指定人员或 App，不返回凭据、成员关系全文、其他人员或自动授予业务权限。

该动作不要求额外 action grant：当前人员始终可以读自己的有效角色事实。它仍须经过 Gate 的 HUMAN 认证、身份状态和 Schema 管道，SERVICE 不可代替，OAuth 委托继续遵守既有一次性断言约束。它不是角色管理入口，不在管理员动作自动授权清单中。

读取者位于 kernel authorization，查询现有有效的 AUTH.MEMBER_OF 和 AUTH_ROLE，包含 HUMAN/角色 ACTIVE、正确 NodeType、平台声明方及成员关系生效/到期条件。管理员事实复用 PlatformAdministratorGuard，不从角色名、Token 字段或客户端标志猜测。单次读取使用一致事务快照，结果不作权限缓存。

App 可以在自己的资源规则中引用这些真实角色 ID；它仍拥有自己的业务资源校验。角色事实绝不是 Framework target/action grant，不替代 Gate 授权、App Manifest 或 SERVICE 身份，不允许借内置 framework.mcp 调业务 SERVICE 动作。Core 不接收 App 组件、业务操作清单或第二套权限表。

## 验证

真实 PostgreSQL 验证普通人员、管理员、失效/到期/撤销成员、停用角色、缺少 HUMAN、退出/过期会话和额外输入拒绝；既有角色管理与 Gate 安全回归保持。通过规范及受影响模块 verify 后再部署。

已使用独立 PostgreSQL 测试实例完成 JDK17 `framework-kernel,framework-core,framework-acceptance-tests -am verify`；Acceptance 共508项、失败0、错误0、跳过0，规范门禁通过。`HumanAuthorizationFactsIntegrationTest` 使用真实初始化管理员和人员登录，`HumanGateIntegrationTest` 额外验证真实 SERVICE Token 不能调用本动作。部署验证另记于集成审核记录，测试通过不代替真实环境接入。
