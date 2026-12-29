# ADR-0171: 测试部署显式允许私网 HTTP

- Status: Accepted
- Date: 2026-12-25
- Decision owners: Framework Core, Framework MCP
- Relates to: ADR-0015, ADR-0016, ADR-0017

## Context

Framework 的生产端点必须使用 HTTPS。151 测试环境位于企业 VPN 内网，目前没有 TLS 终止层，Core 与 MCP 分别通过 RFC1918 地址暴露。继续强制 HTTPS 会阻止真实链路验收；直接允许任意 HTTP 又会降低生产安全边界。

## Decision

1. Core 与 MCP 各自拥有一个默认关闭的 `allow-private-http` 部署开关。只有隔离测试部署可以显式开启。
2. 开关开启后，HTTP 仍只允许 loopback 或 RFC1918 IPv4 字面地址；普通主机名、公网 IP、带凭据的 URI、查询参数和片段继续被拒绝。校验不执行 DNS 解析，避免域名解析变化绕过部署边界。
3. HTTPS 始终允许。开关关闭时保持生产行为：远程 issuer、OAuth resource、Core base URL 和浏览器 Origin 必须使用 HTTPS。
4. Core 使用同一策略校验 OAuth discovery 地址、OAuth client resource 和 CORS Origin，避免同一部署配置在不同入口出现不一致判断。
5. MCP 使用同一策略校验 Core base URL、MCP resource URI 和 Origin；Host 仍由精确 allowlist 独立约束。
6. 该开关不提供 TLS、不会把内网 HTTP 标记为生产安全，也不允许从请求 Host 推导 issuer/resource。

## Configuration

- Core: `FRAMEWORK_AUTH_ALLOW_PRIVATE_HTTP=false`
- MCP: `FRAMEWORK_MCP_ALLOW_PRIVATE_HTTP=false`

151 测试环境显式设置为 `true`；生产部署保持 `false`，并使用 HTTPS 端点与 secure browser cookie。

## Acceptance

- 默认配置拒绝远程 HTTP。
- 显式开关接受 `10.0.0.0/8`、`172.16.0.0/12` 与 `192.168.0.0/16` 字面地址。
- 即使开关开启，仍拒绝公网 HTTP、普通主机名 HTTP、凭据、查询参数和片段。
- 151 环境的 OAuth metadata、401 bearer challenge、OAuth 登录及 MCP `tools/list` 通过真实链路验证。

## Consequences

- VPN 内网测试不再依赖错误的公网测试域名。
- 生产安全默认值不变；任何私网 HTTP 都必须通过部署配置显式声明。
- 将来测试环境增加 TLS 后，只需关闭开关并替换 endpoint，无需兼容层或双配置读取。
