# framework-plugin-auth：认证启动插件

## 职责与边界

一个独立 JAR 拥有 HUMAN/SERVICE 凭据、密码登录、验证码、会话与刷新、Token、OAuth、
动态客户端注册和登录方式扩展。平台通过 framework-api 的通用端口调用它；本模块不导入内核实现。
Gate 授权、角色、App 注册及隔离属于 Kernel，不由本插件接管。

## 源码与数据

`io.framework.auth.AuthenticationAutoConfiguration` 是启动发现入口；
`io.framework.auth.internal` 保存实现和私有 jOOQ 模型；
`io.framework.api.auth` 是本 JAR 自有的 HumanLoginMethod/HumanPrincipal 扩展 API。
配置与迁移位于 `src/main/resources/META-INF/framework/`，表归属为 `fw_auth_*`。
身份状态只通过平台发布的 `fw_identity_state` 投影读取/加锁，禁止写 Node 表或导入其模型。

OAuthTokenService 负责兑换/刷新/撤销入口；IntrospectionService 负责令牌、授权、会话快照验证，
TokenIssuer 负责事务内签发，GrantLifecycleService 负责授权过期/撤销与审计。
拆分必须保留原锁顺序、单次授权码消费和刷新重放撤销语义，拒绝审计仍在兑换事务回滚后单独记录。

## 构建与使用

仓库根目录运行 `mvn -pl framework-plugin-auth -am verify`。
将 target 下的插件 JAR 放入受保护的启动目录，设置 Core 进程的 `LOADER_PATH`，
再按 Core 部署手册提供签名、issuer、audience、数据库等环境配置。
它是必需启动插件，缺失即拒绝启动，不提供普通 FrameworkPluginProvider 或热卸载入口。

HumanLoginMethod 当前交付 password 实现。邮箱、短信或 SSO 可通过显式部署实现该 SPI，
具体发送、验证码校验和凭据存储由扩展负责；当前没有交付真实邮箱/短信登录业务。
扩展不要求修改 Core，不代表任意登录扩展均支持热加载。

普通 App 的人员会话读取使用 `GET /auth/human/session`，Authorization 为 HUMAN Bearer。
成功只返回 `humanNodeId` 和 `sessionId`，响应为 no-store；过期、退出、撤销、身份/凭据变更
与 Token 类型错误均沿用认证验证规则。该接口不返回权限，不替代 Gate 授权，也不允许借用
内置 MCP transport 的 SERVICE introspection。

## 验证与文档

本模块含认证单测；真实启动、身份禁用后旧令牌拒绝、会话与 OAuth 数据库行为在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [部署手册](../docs/runbooks/CORE_V1_DEPLOYMENT.md)
- [认证插件边界](../docs/adr/0177-authentication-plugin-boundary.md)
