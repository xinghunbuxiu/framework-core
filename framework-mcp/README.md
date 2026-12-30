# Framework MCP Adapter

Independent stateless MCP Streamable HTTP resource server for Framework Core.

## 模块维护入口

本模块只适配公开 Gate/OAuth HTTP 协议，不依赖内核实现或数据库，不自行授予业务权限。
`src/main/java/` 是协议实现，`src/test/java/` 覆盖身份、传输与 SDK 调用；运行参数与构建见下文。
认证协议端点由 Core 部署中的认证插件提供，平台 Gate 仍是最终授权边界。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [Core 部署手册](../docs/runbooks/CORE_V1_DEPLOYMENT.md)

## Security contract

- MCP endpoint: `/mcp` (Streamable HTTP protocol methods are protected; only CORS preflight `OPTIONS` bypasses bearer validation).
- Protocol: stateless Streamable HTTP; no MCP session ID.
- Agent requests carry an OAuth 2.1 Bearer access token, not a Framework SERVICE credential.
- The adapter obtains its own short-lived SERVICE token from the built-in Framework MCP credential file. Core creates this owner-only file during deployment initialization; the SERVICE secret is never sent to the agent.
- Every incoming OAuth token is introspected by Core against the exact configured protected-resource URI. Inactive, revoked, expired, wrong-issuer-installation, or wrong-resource tokens are rejected.
- The token must include the `mcp:tools` scope.
- The adapter exposes HUMAN-only Gate actions. SERVICE-only and SERVICE+HUMAN actions require a concrete target App SERVICE context and are not exposed by the shared built-in MCP identity.
- When a tool is invoked, the adapter exchanges the validated OAuth grant for a short-lived HUMAN assertion bound to the original HUMAN session. It never forwards the agent's OAuth token as a HUMAN bearer. The distinct `delegated_human` assertion is bound to the configured Gate audience and authenticated MCP transport SERVICE, persisted for one-time consumption, and sent only as `X-Delegated-Human-Authorization`. The transport SERVICE validates the delegation channel and is not promoted to the action principal.
- Gate remains the final capability authorization authority. OAuth consent does not bypass service permissions, HUMAN roles, app permissions, or action authorization.
- Tool catalogs are loaded for the current server request; OAuth identity and resource context are request-scoped. A client host must separately retain the originating MCP connection when routing same-named tools across multiple servers.
- Origin and Host are validated before Core is called. Responses are no-store.
- OAuth protected-resource metadata is published by Core at `/.well-known/oauth-protected-resource/mcp`; the bearer challenge advertises that metadata URL.

## Required MCP environment

- `FRAMEWORK_CORE_BASE_URL`: absolute Core base URL.
- `FRAMEWORK_MCP_RESOURCE_URI`: canonical public resource URI, e.g. `https://mcp.example.com/mcp`. It must exactly match Core's OAuth resource configuration and the OAuth client registration.
- `FRAMEWORK_MCP_SERVICE_CREDENTIAL_FILE`: absolute path to the owner-only credential file created by Core. Mount the same deployment secret directory read-only in the MCP container.
- `FRAMEWORK_MCP_ALLOWED_ORIGINS`: comma-separated exact browser origins; wildcard origins are rejected.
- `FRAMEWORK_MCP_ALLOWED_HOSTS`: comma-separated exact public Host values, optionally using an explicit wildcard port such as `mcp.example.com:*`.
- `FRAMEWORK_MCP_ALLOW_PRIVATE_HTTP`: defaults to `false`; only isolated test deployments may set `true`, and HTTP remains limited to loopback or RFC1918 IPv4 literals.

## Required Core environment

- `FRAMEWORK_AUTH_ISSUER_URI`: canonical public Auth issuer URI, e.g. `https://auth.example.com`.
- `FRAMEWORK_AUTH_OAUTH_RESOURCE_URI`: exact same URI as `FRAMEWORK_MCP_RESOURCE_URI`.
- `FRAMEWORK_BUILTIN_MCP_ENABLED`: enables one-time built-in MCP identity provisioning after the initial Platform Administrator exists.
- `FRAMEWORK_BUILTIN_MCP_CREDENTIAL_FILE`: Core-side absolute path to the shared owner-only credential file.
- `FRAMEWORK_AUTH_GATE_AUDIENCE_URI`: required exact Gate audience URI for the Core deployment (for example, `https://framework.example.com/gate`). Core fails startup when it is missing or blank. The same value is embedded in SERVICE access tokens and one-time delegated HUMAN assertions. Each independent Core deployment must use a unique audience plus an independent `FRAMEWORK_SERVICE_TOKEN_SIGNING_SECRET`.
- `FRAMEWORK_AUTH_BROWSER_ALLOWED_ORIGINS`: exact browser origin(s) allowed to submit HUMAN login and consent forms.
- `FRAMEWORK_AUTH_BROWSER_COOKIE_SECURE`: keep `true` in production.
- `FRAMEWORK_AUTH_ALLOW_PRIVATE_HTTP`: defaults to `false`; set `true` only for an isolated RFC1918 test deployment.
- `FRAMEWORK_SERVICE_TOKEN_SIGNING_SECRET`: existing Core token-signing secret; at least 32 bytes.

Core exposes:
- `/.well-known/oauth-authorization-server`
- `/.well-known/oauth-protected-resource/mcp`
- `/oauth/authorize` and `/oauth/authorize/decision`
- `/oauth/token`
- SERVICE-protected internal endpoints `/oauth/introspect` and `/oauth/delegate-human`

Register the OAuth client with the exact redirect URI, resource URI, and `mcp:tools` scope. Public clients must use Authorization Code + PKCE S256. Confidential clients use `client_secret_basic`; their secret remains server-side.

## Build and run

~~~bash
mvn -pl framework-mcp -am package
java -jar framework-mcp/target/framework-mcp-0.1.0-SNAPSHOT.jar
~~~

Deploy the adapter separately from Core. Production requires TLS. An isolated VPN test deployment may explicitly enable the two private-HTTP switches described above; this does not make HTTP suitable for production.

## Verification

### Enterprise agent

`agent/src/cli.mjs` is the first-party private-HTTP OAuth client entry point, documented in
[ADR-0175](../docs/adr/0175-explicit-enterprise-mcp-oauth-client.md). Build and test with
`npm test` and `npm run build` in `agent/`. Credentials remain in the user's endpoint-specific directory.
If a refresh response is lost, the client persists an unresolved marker and refuses to replay the old
refresh token. `--login --reauthorize` starts a new browser approval; it does not restore a revoked grant.
No password or token should be copied into chat or project configuration.

The Maven test suite covers SDK-client discovery/list/call, Gate-denial mapping, invalid-input schema rejection before Gate dispatch, per-tool HUMAN delegation, exact OAuth resource matching, protected non-POST transport requests, inactive OAuth token rejection, and the adapter's server-side SERVICE identity boundary. Full repository CI is the release gate.

Dynamic Client Registration is not enabled by this adapter; OAuth clients are provisioned through Framework Auth administration.
