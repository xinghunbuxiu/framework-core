# Isolated test-environment package

Repository-side handoff for DELIVERY_CONTROL deploy-prep item #6. Assembles Core, MCP, the harmless echo fixture, console files, and env templates into one output directory. **Does not deploy.** Live acceptance remains with the operator after explicit approval.

## Assemble

From the repository root on `main`:

```bash
sh scripts/assemble-isolated-test-package.sh /absolute/path/to/framework-isolated-test-out
```

Output layout:

```text
framework-isolated-test-out/
  README.md
  ACCEPTANCE_CHECKLIST.md
  jars/
    framework-core-*.jar
    framework-mcp-*.jar
  fixture-plugins/
    framework-test-plugin-*.jar
    framework-test-plugin-*.jar.sha256
  console/          # copy of framework-test-console/
  env/
    core.env.example
    mcp.env.example
  docs/             # copies of the key runbooks
```

## Operator steps (summary)

1. Provision isolated PostgreSQL + host paths for plugin staging/artifacts/fixture.
2. Copy `env/*.example` to host-protected env files; replace every `REPLACE_*` value; use exact URIs/origins for **this** test deployment only.
3. Place `jars/` on the hosts; point process/systemd managers at them (see `CORE_DEPLOYMENT_AUTOMATION.md`).
4. Copy `fixture-plugins/` to `FRAMEWORK_TEST_FIXTURE_PLUGIN_DIRECTORY`.
5. Host `console/` as a static site; allowlist that exact origin on Core and MCP.
6. Bootstrap the first Platform Administrator, then disable bootstrap env vars.
7. Execute `ACCEPTANCE_CHECKLIST.md` against the live test URLs.

Full fixture semantics: [../FRAMEWORK_TEST_ENVIRONMENT.md](../FRAMEWORK_TEST_ENVIRONMENT.md). Core topology: [CORE_V1_DEPLOYMENT.md](CORE_V1_DEPLOYMENT.md).

## CI packaging smoke

`scripts/ci-assemble-isolated-test-smoke.sh` runs in GitHub Actions after `mvn verify`. It asserts JAR/fixture/console/env/docs layout only. **It is not live acceptance** and does not replace `ACCEPTANCE_CHECKLIST.md`.

## Boundaries

- Single active Core instance only (no horizontal scale-out).
- Never enable `framework-test-fixture` or App Manifest sandbox on production.
- No secrets in Git; no assistant-operated production or test-server deploy in this slice.
