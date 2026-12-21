# ADR-0121: Integration — 出站 SSRF 防护与响应体流式硬限制

- Status: Accepted
- Date: 2026-12-21
- Decision owners: Framework Core
- Relates to: ADR-0034, ADR-0119

## Context

ADR-0034 已禁用重定向并限制 http(s)，但 `HttpRestInvoker` 仍可能：
1. 在 DNS 解析到 loopback / 私网 / link-local / 元数据地址时出站；
2. 先把完整响应读入内存再按字符截断，导致超大响应 OOM。

单实例交付要求 fail-closed 的出站目标策略与流式硬上限。

## Decision

1. 每次 `http.rest` 出站前由 `OutboundUrlGuard` 校验绝对 URI：
   - 仅 `http` / `https`；禁止 userinfo
   - `InetAddress.getAllByName(host)`（可注入解析器便于测试）
   - 任一解析地址落入 loopback / unspecified / multicast / link-local /
     site-local（RFC1918）/ ULA（fc00::/7）/ CGNAT（100.64/10）/
     文档与保留段（含 240/4）→ 拒绝
   - 云元数据常见地址 `169.254.169.254` 已由 link-local 覆盖
2. 发送前执行两次解析校验，缩小 DNS rebinding 窗口；**不**实现 TLS 层 IP pinning
   （HTTPS 证书/SNI 仍绑定主机名）。重定向继续 `NEVER`，若未来启用必须逐跳重跑守卫。
3. 响应体使用 `BodyHandlers.ofInputStream()` + 字符流读取，硬上限
   `65_536` 字符（与 ADR-0034 一致）；超限设 `truncated=true` 并丢弃剩余字节，
   不得先完整缓冲再截断。
4. 请求体超过 `65_536` 字符在客户端直接拒绝。
5. 生产 `HttpRestInvoker` 默认禁止 loopback；仅测试工厂
   `forLocalLoopbackTests()` 可放开，不得用于生产装配。

## Non-goals

- 可配置出站 allowlist / 企业代理例外
- HTTPS 连接级 IP pinning 或自定义 TrustManager
- 通用重定向跟随

## Consequences

- 指向内网与元数据的 CONNECTION invoke / Sync execute 失败关闭。
- 超大第三方响应不再把完整载荷留在堆中。
- DNS rebinding 残差在 HTTPS 场景仍存在；依赖双解析 + 禁重定向降低风险。
