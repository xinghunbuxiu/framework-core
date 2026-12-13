# Framework Core observability deployment

Release commit: `75833103fd275e172f2a6d65140cf951fbab944d`

This deployment adds runtime-event recording, protected runtime-event queries, and read-only database diagnostics to Framework Core. The static test console has already been deployed separately to Cloudflare Pages from commit `7c308ca94385a38cc8f702cc9a151163a8d695af`.

## Scope

Deploy **Framework Core only**. No MCP adapter change is required for this release.

Included:
- Correlation ID propagation through the Core HTTP request boundary.
- Gate invocation and authentication/authorization decision events in `fw_runtime_event`.
- Protected Gate action `core.runtime-event.list`.
- Protected Gate action `core.database.diagnostics`.
- Flyway migration `V33__create_runtime_event_log.sql`.
- Console view: **数据库诊断**.

The latest CI run for the release commit completed successfully.

## Preconditions

1. Use the existing Framework Core test-server checkout and its existing runtime (systemd or the current nohup Java process). Do not create a second Core instance.
2. Confirm the checkout is on `main` and has no modifications to tracked files. Untracked build outputs such as `target/` are allowed.
3. Confirm PostgreSQL is reachable and the existing Core database is the intended test database.
4. Take a PostgreSQL backup and verify that the backup file is non-empty and stored outside the repository.
5. Keep the existing `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`, and `FRAMEWORK_SERVICE_TOKEN_SIGNING_SECRET` unchanged. Do not paste secrets into chat or commit them.
6. Keep the deployment as a single active Core instance. The plugin lifecycle is not horizontally scalable.

Do not enable `framework-test-fixture` or `FRAMEWORK_TEST_FIXTURE_ENABLED` for this deployment.

## 1. Check the existing service and checkout

Run on the test server:

```bash
cd /path/to/the/existing/framework-core-checkout
git status --short
git branch --show-current
git rev-parse HEAD
systemctl status framework-core.service --no-pager
systemctl show framework-core.service --property=ExecStart --value
```

Expected branch: `main`. Tracked files must be unmodified. For systemd hosts, confirm the unit name and JAR path from the existing service configuration; do not guess. If the unit is not named `framework-core.service`, use the real name in the deployment config. For nohup hosts, confirm the absolute JAR path, workdir, and current process command line instead of `systemctl`.

## 2. Back up PostgreSQL

Use the database name and authentication method from the existing server configuration. Example only (replace the placeholders with the real database name and backup destination):

```bash
sudo install -d -m 0700 /var/backups/framework-core
DATABASE_NAME='replace-with-the-real-database-name'
sudo -u postgres pg_dump -Fc --no-owner --no-acl -d "$DATABASE_NAME" \
  -f /var/backups/framework-core/pre-observability-$(date -u +%Y%m%dT%H%M%SZ).dump
sudo -u postgres pg_restore --list /var/backups/framework-core/pre-observability-*.dump >/dev/null
```

If PostgreSQL is not managed by the local `postgres` OS account, use the server's existing secure database backup method instead. Do not put a database password directly in the command line. Verify the exact backup file and timestamp before continuing.

## 3. Deploy the Core JAR

### Recommended: use the repository deployment script

The repository includes a guarded deployment script. It:
- Supports `systemd` or `process` (`nohup java -jar`) via `/etc/framework/core-deploy.conf`.
- Requires `main` with no tracked local modifications and an already active runtime.
- Requires an explicit PostgreSQL-backup confirmation, then backs up the current JAR **before** `mvn clean`.
- Fetches and fast-forward pulls `origin/main`, then builds Core with Maven.
- Replaces or reuses the deploy JAR path, restarts through the configured manager, and checks the HTTP endpoint.
- Restores the previous JAR if stop/start/readiness fails.

Create its local configuration from the example, then edit the service name and paths only if the existing installation differs:

```bash
sudo install -d -m 0750 /etc/framework
sudo install -m 0640 scripts/deploy/core-deploy.conf.example /etc/framework/core-deploy.conf
sudoedit /etc/framework/core-deploy.conf
```

The default example expects:
- systemd unit: `framework-core.service`
- local health URL: `http://127.0.0.1:8080/auth/human/login`
- JAR path: discovered from the service's existing `ExecStart`
- JAR backup directory: `/var/backups/framework-core`


#### Process mode (nohup java -jar)

Set the following in `/etc/framework/core-deploy.conf`, using the real checkout and JAR paths on that host:

```bash
FRAMEWORK_CORE_MANAGER="process"
FRAMEWORK_CORE_JAR="/root/framework-core/framework-core/target/framework-core-0.1.0-SNAPSHOT.jar"
FRAMEWORK_CORE_WORKDIR="/root/framework-core"
FRAMEWORK_CORE_PID_FILE="/run/framework-core.pid"
FRAMEWORK_CORE_LOG_FILE="/var/log/framework-core/core.log"
FRAMEWORK_CORE_ENV_FILE="/etc/framework/core.env"
```

Create `/etc/framework/core.env` locally from the existing Core process environment. Preserve the currently required `SPRING_*`, `JWT_*`, and `FRAMEWORK_*` settings and their actual values; do not paste them into Git or chat. This is a trusted shell environment file, so use valid shell assignments/exports. Restrict it to root: `sudo chown root:root /etc/framework/core.env && sudo chmod 0600 /etc/framework/core.env`. The script refuses an env file that is not root-owned or grants group/other access.

The first process-mode run can adopt the already-running nohup process when exactly one Java process’s `-jar` argument canonicalizes to the configured absolute JAR. Relative arguments such as `framework-core/target/….jar` are resolved against that process’s `/proc/<pid>/cwd`, so they match the absolute `FRAMEWORK_CORE_JAR` when the workdir is correct. If there are zero or multiple matches, or a PID file points to a different process, it refuses to signal any process; it never falls back to `pkill java`.

The process manager starts with `nohup java -jar`, redirects output to the configured log file, and stores the PID at the configured PID file. Keep the env file and runtime paths outside the Git checkout.

Run from the repository checkout:

```bash
sudo scripts/deploy/deploy-core.sh
```

When prompted, enter `DB_BACKUP_DONE` only after the PostgreSQL backup has completed and been checked.

### Manual alternative

If the guarded script cannot be used, first inspect the actual systemd `ExecStart` and determine the current JAR path. Then:

```bash
git fetch origin main
git pull --ff-only origin main
git merge-base --is-ancestor 75833103fd275e172f2a6d65140cf951fbab944d HEAD
mvn -pl framework-core -am clean package
```

After verifying the build artifact exists at `framework-core/target/framework-core-0.1.0-SNAPSHOT.jar`, back up the current deployed JAR, install the new JAR to the exact path used by `ExecStart`, and restart the existing service:

```bash
CORE_UNIT='framework-core.service' # change if the existing unit has a different name
sudo systemctl restart "$CORE_UNIT"
sudo systemctl status "$CORE_UNIT" --no-pager
```

Do not guess the destination JAR path or systemd unit name.

## 4. Verify Core startup and migration

For systemd mode, inspect the unit and journal:

```bash
CORE_UNIT='framework-core.service' # use the actual existing unit name
sudo systemctl is-active "$CORE_UNIT"
sudo journalctl -u "$CORE_UNIT" -n 200 --no-pager
```

For process mode, inspect the PID and configured application log:

```bash
sudo cat /run/framework-core.pid
sudo tail -n 200 /var/log/framework-core/core.log
```

Use the actual PID/log paths from `core-deploy.conf`.

Confirm all of the following in the startup logs:
- Spring Boot completed startup and Core is ready.
- Flyway applied `V33__create_runtime_event_log` successfully, or reports it already applied.
- No Flyway validation/migration error occurred.
- No database connection, jOOQ, or application startup failure occurred.

Check the local HTTP endpoint:

```bash
curl -sS -o /dev/null -w 'HTTP %{http_code}\n' \
  http://127.0.0.1:8080/auth/human/login
```

The login endpoint may reject a GET request with a method/authentication status such as 400, 401, 405, or 422. This check only confirms that the application endpoint responds; it is not a successful login or a complete functional test.

If startup or migration fails, stop here. Do not repeatedly restart the service or manually edit Flyway history. Preserve the logs and report the exact error.

## 5. Verify through the test console

Open:

https://framework-test-console.pages.dev

1. Log in using the existing Platform Administrator HUMAN account.
2. Open **数据库诊断**.
3. Click **读取数据库状态**.
4. Confirm:
   - Connection is `connected: true`.
   - Database product is PostgreSQL.
   - Latest successful migration includes `33`.
   - `fw_runtime_event` appears in the table list.
   - `fw_runtime_event` appears in the table-count list.
5. Open **请求审计** and confirm new Gate/security events appear. Use a correlation ID to inspect a single request chain where possible.

If the console returns HTTP 401/403, do not create a SERVICE credential as a workaround. This console uses the HUMAN administrator session. Record the status and correlation ID (if returned), but never share access tokens, passwords, cookies, or secrets.

## 6. Rollback

If the new Core JAR fails readiness, restore the previous JAR and restart the same service. When the guarded deployment script is used, it automatically attempts this on restart/readiness failure. For a manual rollback, use the exact backup JAR created before replacement.

The V33 migration is additive: it creates the runtime-event table and indexes. A binary rollback does **not** require deleting the table. Do not drop `fw_runtime_event`, edit `flyway_schema_history`, or run Flyway clean as part of rollback. Keep the database backup until the deployment is accepted.

After rollback, verify the old Core service is healthy and retain the failed deployment logs for diagnosis.

## Completion report

After deployment, report only:
- deployed Git commit;
- whether Core service is active;
- whether V33 succeeded;
- the database diagnostics connection/migration result;
- any error message with secrets and personal data removed.

No passwords, tokens, cookies, or signing secrets are needed for follow-up diagnosis.
