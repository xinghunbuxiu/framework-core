# Isolated test acceptance checklist

Operator-only. Do not mark items done without live evidence from the isolated deployment.

## Preconditions

- [ ] Dedicated PostgreSQL database (not production)
- [ ] Core + MCP JARs from `scripts/assemble-isolated-test-package.sh`
- [ ] Test fixture plugin JAR + `.sha256` in the configured fixture directory
- [ ] Static `framework-test-console` hosted separately (Pages or equivalent)
- [ ] Exact CORS / MCP origin / Gate audience configured (no wildcards)
- [ ] First Platform Administrator provisioned (`FIRST_PLATFORM_ADMINISTRATOR.md`), then bootstrap disabled

## Live acceptance

- [ ] Core health / login form reachable over TLS
- [ ] Browser console: explicit test-environment confirmation
- [ ] HUMAN login / refresh / logout
- [ ] OAuth consent + token path (when MCP dual-principal tools are used)
- [ ] SERVICE credential create (Platform Admin) + Client Credentials token
- [ ] Gate Catalog lists `framework.test.echo`
- [ ] REST Gate invoke echo: `{"message":"rest-ok"}` → `ok=true`
- [ ] MCP `server/discover` + `tools/list` includes `framework.test.echo`
- [ ] MCP tools/call echo: `{"message":"mcp-ok"}` → same result
- [ ] Correlation ID matches authorization audit evidence
- [ ] Invalid echo input rejected at Gate / MCP schema boundary

## Explicit non-goals (do not claim from this package)

- Production deploy or production secrets
- Payment / EMAIL / SMS / PUSH / external LLM / device hardware live e2e
- App Manifest **production** registry adapter (sandbox only on this profile)
