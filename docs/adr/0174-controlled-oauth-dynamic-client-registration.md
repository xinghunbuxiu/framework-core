# ADR-0174：受控 OAuth 动态客户端注册

- 状态：Accepted
- 日期：2026-12-29
- 关联：ADR-0015、ADR-0171、ADR-0173

## 背景

Framework MCP 使用 OAuth Authorization Code + PKCE 委托当前 HUMAN。Agent Host 首次连接
MCP 时按 RFC 7591 查询授权服务器 metadata，并在没有预登记客户端的情况下调用动态客户端
注册端点。Core 之前没有发布 `registration_endpoint`，`POST /register` 返回 404，导致
`jtyd-framework-mcp` 虽已安装但无法完成真实授权。

动态注册是未认证入口，不能把它实现成无限制的通用 OAuth 客户端创建接口，也不能把自动
注册伪装成管理员手工创建。

## 决策

1. 动态注册默认关闭；只有部署显式设置 `framework.auth.oauth.dynamic-registration.enabled=true`
   时，metadata 才发布 `registration_endpoint`，并启用 `POST /register`。
2. 端点只创建 Public Client，不签发 Client Secret；`token_endpoint_auth_method` 必须为
   `none`，只允许 Authorization Code、Refresh Token、`response_type=code` 和 PKCE S256。
3. 授权范围固定为 `mcp:tools`，resource 固定为部署的
   `framework.auth.oauth.resource-uri`。客户端不能通过注册请求扩大范围或切换 resource。
4. redirect URI 必须精确登记：远程地址只允许 HTTPS；HTTP 只允许 loopback；禁止通配符、
   userinfo、query 和 fragment。
5. 注册请求使用 PostgreSQL advisory transaction lock 串行检查数据库窗口计数。所有进入
   业务校验的请求先写入 attempt 记录，因此多实例和进程重启不能重置限流。
6. OAuth client 记录增加 `registration_source=ADMIN|DYNAMIC`。动态注册创建者为保留的
   Platform Node；生命周期审计 actor 为 `SYSTEM`，reason 为 `DYNAMIC_REGISTERED`。管理员
   创建仍保持 `HUMAN/ADMIN_CREATED`。
7. 注册响应和错误响应均禁止缓存。OAuth token 仍由 Agent Host 保管，不写入项目文件。

## 非目标

- 不提供匿名 Confidential Client 或 Client Secret 动态签发。
- 不支持软件声明、任意 scope/resource 或通配 redirect URI。
- 不替代 Studio 的 App 注册，也不把 OAuth client 当成业务 App。

## 验收

- 默认配置不发布注册端点；测试环境显式开启后 metadata 发布准确 `/register`。
- RFC 7591 Public Client 请求返回 201，数据库记录来源和 SYSTEM 审计准确。
- 非法 redirect、鉴权方式、grant、response type 或 scope 返回规范 JSON 错误且不创建 client。
- 数据库窗口限流跨 Core 实例生效。
- 真实 `codex mcp login jtyd-framework-mcp` 完成回调、token、`tools/list` 和至少一次
  HUMAN-only Gate 调用。
