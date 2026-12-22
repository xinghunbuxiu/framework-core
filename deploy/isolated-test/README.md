# Isolated test-environment package

This directory holds **templates** for an isolated Framework Core + MCP + test-console + echo-fixture deployment. It does **not** contain secrets, production credentials, or a live deploy.

Assemble build artifacts with:

```bash
sh scripts/assemble-isolated-test-package.sh /absolute/path/to/output
```

Then follow `docs/runbooks/ISOLATED_TEST_ENVIRONMENT_PACKAGE.md` and `docs/FRAMEWORK_TEST_ENVIRONMENT.md`.

**Production deployment remains unauthorized.** The operator provisions infrastructure, TLS, DNS, database, and secrets, then runs live acceptance. The assistant does not deploy.
