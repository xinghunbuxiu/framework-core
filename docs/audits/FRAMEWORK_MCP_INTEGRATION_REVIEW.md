# Framework MCP 接入问题记录

- 日期：2026-12-29
- 范围：新 Framework Core、内置 Framework MCP、151 隔离测试环境

| 问题 | 影响 | 状态 | 处理依据 |
| --- | --- | --- | --- |
| Compose 在选择 profile 前解析 MCP 密钥 | Core 独立部署被无关密钥阻断 | 已修复 | MCP 凭据改为 Core 初始化的共享文件 |
| 发布过程复用服务器旧 JAR | 服务器代码与本地结论不一致 | 已修复，待固化验收 | 发布必须本地打包、同步产物、无缓存重建 |
| MCP 依赖手工 SERVICE 凭据和动态 client ID 白名单 | 环境易错配，密钥容易泄露 | 已修复 | ADR-0172 |
| HUMAN-only 管理动作被 MCP 隐藏 | 无法通过 MCP 注册、查询 App | 已修复，待真实 OAuth 验收 | ADR-0173 |
| 共享 MCP 暴露 SERVICE 业务动作但没有目标 App 上下文 | 可能误用 `framework.mcp` 身份或持续 403 | 已隔离；目标 App 上下文待单独设计 | ADR-0173 |
| Agent Host OAuth client 自动登记缺失 | Codex 已读取 metadata，但 `AUTO` 选择 DCR 并请求 `/register`，Core 返回 404；CIMD 因未公布 `none` 客户端元数据而不可用 | 修复中：ADR-0174、V129；待测试环境真实 OAuth 验收 | 受控 Public Client DCR；禁止猜测 client ID/callback 或手工写 Host token |
| MCP 401 指向自身不存在的 protected-resource metadata | Host 按同源 `WWW-Authenticate` 访问 MCP 端口得到 404，随后回退到错误的 MCP `/register` | 已修复并部署；同源 metadata GET 200，challenge 指向准确 URL | MCP 按 RFC 9728 同源提供 metadata；其中 authorization server 指向 Core |
| 当前 shell 的 npm Codex 包缺少原生可执行文件 | `codex mcp login` 在启动前报 ENOENT，无法用于验收 | 已定位；使用桌面端内置 Codex CLI 继续验收 | 安装器后续应检测 wrapper 的原生二进制完整性 |
| Codex 原生 OAuth discovery 拒绝被发现的私网授权地址 | MCP metadata 正常后，Host 报 `No advertised OAuth authorization server published usable metadata`；尚未向 Core 提交 DCR | 处理中；验证显式信任私网 HTTP 的标准 OAuth 客户端适配器 | 服务端私网 HTTP 开关不能改变第三方 Host 网络策略；不要求企业改用公网服务，不关闭 issuer/PKCE/state 校验 |
| mcp-remote allow-http 不应用到 OAuth token endpoint | DCR 和真实浏览器回调成功，随后报 InsecureTokenEndpointError | 第一方会话适配器已完成真实 OAuth 登录 | openid-client 正式 allowInsecureRequests + 精确私网/issuer 边界；不修改依赖源码 |
| MCP 服务只提供 2026-07-28，旧客户端 initialize 被拒绝 | OAuth 成功后官方旧客户端报 -32022 Unsupported protocol version 2025-11-25 | 修复中 | 使用固定版本标准双协议 transport 完成客户端协议转换，不增加服务端旧业务接口 |

## 内网客户端修复计划

1. 保留 Core/MCP 的独立部署、同源资源 metadata、DCR 和逐人 OAuth 授权。
2. 使用明确支持可信私网 HTTP 的标准 OAuth 客户端作本机传输适配；先独立验证，再决定安装器登记方案。
3. 适配器只转发当前新 Framework 的 HTTP MCP，不能加载旧 Sass bundle；固定 HTTP transport，禁止 SSE 或旧 API 回退。
4. 凭据仅由客户端保存在用户目录，按 endpoint/用户隔离，不写入 App 仓库。
5. 实际完成 OAuth、tools/list 和 HUMAN-only 调用后，才关闭此问题并继续 AI-working。

关闭标准：代码测试通过不等于现场关闭；涉及 OAuth/MCP 的问题还必须在 151 测试环境完成
metadata、401 challenge、OAuth 登录、工具发现和至少一次 HUMAN-only Gate 动作调用。当前前三项中
metadata 与 challenge 已通过；`/register` 的本地实现和数据库测试已通过，但必须部署后重新执行
真实 Agent Host OAuth、工具发现和 HUMAN-only Gate 调用，才能把该项标记为已关闭。
