# Framework Test Console

A static integration console for Framework Core REST Gate and the separately deployed framework-mcp Streamable HTTP adapter.

## 模块维护入口

本目录是静态测试客户端，不属于 Core 运行时。入口为 index.html、app.js 和样式文件，
仅调用公开 REST/OAuth/Gate/MCP；客户端选项不能替代服务端授权。
仓库根目录执行 `node --check framework-test-console/app.js` 检查语法，交互流程仍需浏览器验收。
无需 Maven 或前端构建；部署和使用方式见下文。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [隔离测试环境](../docs/FRAMEWORK_TEST_ENVIRONMENT.md)

## Cloudflare Pages deployment

This repository is connected to the Cloudflare Pages project:

- Project: framework-test-console
- URL: https://framework-test-console.pages.dev
- Root directory: framework-test-console
- Build command: leave empty
- Build output directory: .
- Production branch: main

The console is static and has no build-time secrets. Tokens exist only in the open page's memory. The MCP OAuth PKCE flow may briefly write a non-secret pending state (verifier/state) to `sessionStorage` for the redirect round-trip.

## Required server configuration

Set the exact Pages origin on Framework Core:

- FRAMEWORK_CORS_ALLOWED_ORIGINS=https://framework-test-console.pages.dev

Core also auto-allows the issuer origin from `FRAMEWORK_AUTH_ISSUER_URI` so Core-hosted browser login/consent form posts are not rejected by Spring CORS.

Set the exact Pages origin and public MCP hostname on framework-mcp:

- FRAMEWORK_MCP_ALLOWED_ORIGINS=https://framework-test-console.pages.dev
- FRAMEWORK_MCP_ALLOWED_HOSTS=your-mcp-hostname

For local development, use explicit localhost origins/hosts. Wildcard origins are rejected.

## Use

The dedicated `framework.test.echo` action is available only when the Framework deployment explicitly enables the `framework-test-fixture` profile and installs the separately built `framework-test-plugin`. It is not included in ordinary production deployments. See `docs/FRAMEWORK_TEST_ENVIRONMENT.md` for setup.

1. Enter the deployed Framework Core base URL and MCP endpoint ending in /mcp, then confirm this is an isolated test environment.
2. Sign in with the HUMAN test administrator account. The Access Token is placed in the HUMAN field; the Refresh Token stays in the page's memory.
3. If the test App already has an active APP Instance and SERVICE Identity connected by the required system relations, enter their Node IDs and create a SERVICE credential through the protected Auth Gate action. The Client Secret is returned once.
4. Use the Client ID and Client Secret to request a SERVICE Access Token. The console places it in the SERVICE field; the Client Secret is cleared after the token request.
5. Load the Gate catalog (schemaVersion 2). Inspect capability packs (complete vs missingCapabilities). Optionally filter actions by pack and submit `auth.app-action-request.submit-pack` with an **explicit** Manifest version (no console default). As Platform Administrator, list pending requests for an App Node and run `review-batch` (all-or-nothing). Then select an action for POST /gate/invoke.
6. Click **授权 MCP** to complete OAuth Authorization Code + PKCE (`mcp:tools` against the MCP resource). The console stores the resulting OAuth access token and uses it for MCP `Authorization` (not the SERVICE token). Then run server/discover, tools/list, and tools/call.
7. Compare correlation IDs with Framework audit records where the caller is authorized to read them.

The required active system relation chain is: APP `SYS.APP_SERVICE_IDENTITY` SERVICE Identity; APP Instance `SYS.INSTANCE_OF_APP` APP; and APP Instance `SYS.INSTANCE_USES_IDENTITY` SERVICE Identity. The credential action validates this chain; it does not create or repair App registry data.

The console sends credentials only to the two endpoint URLs explicitly entered by the operator. It does not log token values, store credentials, or call third-party analytics services.

Cloudflare Pages watches the repository's `main` branch; the project root directory scopes the deployment to this console. A repository path filter is configured for files under `framework-test-console/`.
