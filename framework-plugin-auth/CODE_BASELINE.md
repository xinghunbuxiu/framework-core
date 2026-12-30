---
document_type: module_code_baseline
schema_version: 1
module: framework-plugin-auth
role: startup-plugin
status: active
allowed_internal_dependencies: ["framework-api"]
standards: ../docs/engineering/CODE_STANDARDS.md
---

# 认证插件代码基线

本 JAR 拥有 HUMAN/SERVICE 凭据、会话、Token、OAuth、验证码、登录方式扩展及 fw_auth_* 迁移。
作为必需启动插件独立装载；未提供实现时核心无法满足认证端口，启动失败。禁止普通热卸载。
核心仅通过平台通用身份校验/引导接口协作；本插件不 import 内核或业务插件实现。
Node 状态通过平台发布的 fw_identity_state 只读/加锁投影验证，保留凭据+身份 revision 的事务边界；禁止写该投影。
新库核心不建认证表；本插件使用独立迁移历史；历史库完成 V129 且所有表均存在时才接管 V1。
历史迁移不得改写。公开扩展 SPI 与实现同 JAR；新邮箱、短信、SSO 登录方式不改核心。
OAuthTokenService 编排兑换、刷新及撤销；OAuthTokenIssuer 签发令牌，
OAuthTokenIntrospectionService 验证当前令牌与身份快照，OAuthGrantLifecycleService
维护授权和刷新族生命周期，OAuthTokenEvents 连接可选运行事件端口。
拆分不改变授权锁顺序、刷新重放判断或审计与状态共同提交的事务要求。
手写源码和测试必须通过父 POM 的 Spotless；生产源码还须通过 Checkstyle 命名、接口注释和复杂度规则。
验证：插件单测、缺少认证拒绝启动、账号/会话/令牌撤销、OAuth、验证码并发/重放和完整平台验收。

普通 App 可通过 `GET /auth/human/session` 读取当前 HUMAN 身份与会话标识。该端口只接受
Authorization Bearer，复用完整 Token、会话、凭据和身份 revision 验证，并禁止缓存；
不返回 Token、签名材料、认证属性或角色权限，不接受 SERVICE/OAuth Token 代替人员令牌。
身份验证不等于业务授权，App 和 Gate 仍分别校验目标范围和实际动作权限。
