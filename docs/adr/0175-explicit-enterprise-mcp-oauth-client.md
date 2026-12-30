# ADR-0175：企业内网 MCP OAuth 客户端

- 状态：Accepted
- 依据：企业 VPN 测试环境明确允许私网 HTTP，仍需每人 OAuth 授权。
- 关联：ADR-0171、ADR-0174。

## 问题证据

Codex 原生 OAuth discovery 拒绝发现的私网授权服务器。标准 mcp-remote 0.20.0 的
`--allow-http` 可以访问 MCP 并完成 DCR、浏览器授权，但 token exchange 抛出
`InsecureTokenEndpointError`，不把该选项应用到 OAuth token 端点。服务端配置不能修改
第三方客户端策略。

## 决策

1. 新增第一方本机传输适配器，仍只连接新 Framework HTTP MCP；保留 `jtyd-framework-mcp`
   身份，不加载旧 Sass bundle，不增加服务端旧接口。
2. 使用 openid-client 的标准 DCR、Authorization Code、PKCE、state、refresh 实现，
   不自行实现 OAuth 密码学。私网 HTTP 必须显式开启，且只允许字面 RFC1918 或 loopback；
   issuer、resource 和端点 origin 必须准确绑定。
3. 使用官方 MCP SDK 在 stdio 与 Streamable HTTP 之间转发消息；不复制工具目录或 Gate。
   不自动切换 SSE、旧 API、其他实例或 SERVICE 身份。
4. OAuth 凭据保存到用户目录的 endpoint 独立目录，目录 0700、文件 0600。项目文件只保存
   连接事实，不保存 token。跨进程认证/refresh 使用同一 endpoint 的文件锁。
5. HTTPS 环境可继续用 Host 原生 HTTP OAuth；可信私网 HTTP 环境显式选择此客户端适配器。
   安装器根据明确选择登记一种传输，不在失败后偷偷回退。

## 验收

离线测试证明回调 state、准确 resource、DCR、token refresh、文件权限与 origin 边界；
151 现场完成真实 HUMAN 授权、tools/list、core.app.list；不同 endpoint 的凭据不可交叉使用。

## Refresh 结果未确定的恢复边界

refresh 可能已经被服务器消费，但客户端因断连或进程中断未保存替换凭据。客户端必须在提交前持久化未决标记，且原子同步保存新会话；下次发现相同旧 refresh 的未决结果时，不得重放，须明确要求人员重新授权。若当前凭据已是另一枚 refresh，可清理已完成旧操作的残留标记。人员明确重新授权成功后替换会话并清理标记；失败不删除旧记录。服务器的 refresh 复用撤销保持不变，不得通过恢复数据库 grant 或放宽验证解决客户端结果丢失。
