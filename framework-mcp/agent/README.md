# Framework MCP 企业客户端

用于明确允许 VPN 私网 HTTP 的测试环境。它保持新 Framework 服务端、逐人 OAuth 与 Gate
不变，解决 Host 的私网 discovery/token endpoint 限制和 MCP 2025/2026 协议差异。
设计依据见 ADR-0175。

```sh
npm ci
npm test
npm run build
node dist/jtyd-framework-oauth-mcp.mjs --url http://192.168.32.151:18089/mcp --issuer http://192.168.32.151:18088 --allow-private-http --login
```

正式安装由 `jtyd-mcp install framework studio` 完成。客户端构建目录作为分发脚本的
`--framework-agent-root`，包含 OAuth 会话客户端、标准 HTTP transport 和第三方许可证。
不要求用户单独安装 npm 依赖。生产 HTTPS 可直接使用 Host 原生 OAuth。

凭据保存到当前用户 `~/.config/jtyd/framework-oauth/`，按 resource/issuer 分目录。
目录权限 0700、文件 0600；认证和 refresh 持有 endpoint 级进程锁。不会写入项目文件。
授权失效时应重新进行正常 OAuth 登录，不能复制其他用户的凭据。
