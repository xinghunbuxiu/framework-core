# Framework Test Console

A static integration console for Framework Core REST Gate and the separately deployed framework-mcp Streamable HTTP adapter.

## Cloudflare Pages deployment

This repository is connected to the Cloudflare Pages project:

- Project: framework-test-console
- URL: https://framework-test-console.pages.dev
- Root directory: framework-test-console
- Build command: leave empty
- Build output directory: .
- Production branch: main

The console is static and has no build-time secrets. It does not use localStorage or sessionStorage; tokens exist only in the open page's memory.

## Required server configuration

Set the exact Pages origin on Framework Core:

- FRAMEWORK_CORS_ALLOWED_ORIGINS=https://framework-test-console.pages.dev

Set the exact Pages origin and public MCP hostname on framework-mcp:

- FRAMEWORK_MCP_ALLOWED_ORIGINS=https://framework-test-console.pages.dev
- FRAMEWORK_MCP_ALLOWED_HOSTS=your-mcp-hostname

For local development, use explicit localhost origins/hosts. Wildcard origins are rejected.

## Use

The dedicated `framework.test.echo` action is available only when the Framework deployment explicitly enables the `framework-test-fixture` profile and installs the separately built `framework-test-plugin`. It is not included in ordinary production deployments. See `docs/FRAMEWORK_TEST_ENVIRONMENT.md` for setup.

1. Enter the deployed Framework Core base URL and MCP endpoint ending in /mcp.
2. Paste a valid Framework SERVICE access token. Paste a HUMAN access token only when testing actions that require HUMAN authentication.
3. Load the Gate catalog and select an action to test POST /gate/invoke.
4. Run server/discover, tools/list, and tools/call to test MCP.
5. Compare correlation IDs with Framework audit records where the caller is authorized to read them.

The console sends credentials only to the two endpoint URLs explicitly entered by the operator. It does not log token values, store credentials, or call third-party analytics services.

Cloudflare Pages watches the repository's `main` branch; the project root directory scopes the deployment to this console. A repository path filter is configured for files under `framework-test-console/`.
