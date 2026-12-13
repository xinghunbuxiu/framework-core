# Framework Core deployment automation

These scripts automate deployment of the Core JAR on a Linux server. They support two runtime managers:

- `systemd` — unit managed by systemd (`ExecStart` points at the Core JAR)
- `process` — `nohup java -jar` with a PID file, log file, and optional env file

They intentionally do not configure Nginx, Cloudflare, DNS, firewall rules, database credentials, or the systemd unit itself.

## One-time server setup

1. Clone the repository into a dedicated deployment checkout on the Core server.
2. Ensure the dedicated checkout is root-owned (the scripts run Git and Maven as root). Tracked files on `main` must not have local modifications; untracked build outputs such as `target/` are allowed.
3. Install the required Java 17, Maven, Git, and curl. systemd is required only for `FRAMEWORK_CORE_MANAGER=systemd`.
4. Copy `scripts/deploy/core-deploy.conf.example` to `/etc/framework/core-deploy.conf`, choose `systemd` or `process`, and set only the real paths/unit name for that host. Do not guess. Protect the file with root ownership and mode 0600.
5. Ensure the operator can write the deployment and backup directories.

### systemd mode

Confirm the existing Core service is a systemd unit whose `ExecStart` references the deployed JAR (absolute path preferred). The deploy script resolves the JAR from `ExecStart` (and `WorkingDirectory` when the JAR token is relative). If it cannot prove a single target path, it stops without changing files.

### process mode (nohup)

Set absolute `FRAMEWORK_CORE_JAR`, `FRAMEWORK_CORE_WORKDIR`, `FRAMEWORK_CORE_PID_FILE`, and `FRAMEWORK_CORE_LOG_FILE`. Optionally set `FRAMEWORK_CORE_ENV_FILE` to a root-owned `0600` shell environment file with the existing `SPRING_*` / `JWT_*` / `FRAMEWORK_*` exports. Never commit that file.

The first process-mode run may adopt an already-running Java process when exactly one process’s `-jar` argument canonicalizes to the configured JAR. Relative `-jar` arguments are resolved against that process’s `/proc/<pid>/cwd`, so a historical start such as `java -jar framework-core/target/….jar` from the workdir still matches an absolute configured path. Zero or multiple matches refuse to signal any process; the scripts never fall back to `pkill java`.

After adoption or a managed start, the process manager always launches with the configured absolute JAR path so later deploys stay stable.

## Normal deployment

From the repository checkout:

~~~bash
sudo bash scripts/deploy/deploy-core.sh
~~~

The script:

1. Requires `main` with no tracked local modifications and an already active runtime.
2. Asks you to confirm a PostgreSQL backup (`DB_BACKUP_DONE`).
3. Backs up the currently deployed JAR **before** `mvn clean` (required when the deploy JAR path is the Maven target path).
4. Fast-forward updates from `origin/main` and builds with Maven.
5. Installs the new JAR (or uses the build target in place when paths coincide).
6. Stops/starts through the configured manager and checks the application endpoint.
7. Restores the previous JAR and restarts if stop/start/readiness fails.

The default readiness probe sends GET to `/auth/human/login` and accepts HTTP 400, 401, 405, or 422. Override URL and accepted codes in the protected config file when needed.

## Health check

~~~bash
sudo bash scripts/deploy/health-check.sh
~~~

## Rollback

~~~bash
sudo bash scripts/deploy/rollback-core.sh
~~~

The script selects the newest backup by default and requires typing `ROLLBACK`. An explicit backup path can be passed as the first argument.

## First Platform Administrator is not part of deployment

The initial administrator is a separate, one-time bootstrap operation. Do not set `FRAMEWORK_INITIAL_ADMINISTRATOR_*` variables in the normal deployment configuration and do not store the initial password in this repository or in the deployment config.

Follow [FIRST_PLATFORM_ADMINISTRATOR.md](FIRST_PLATFORM_ADMINISTRATOR.md) for the one-time provisioning procedure. Supply the password through a secret manager or a protected, temporary environment injection mechanism. After successful provisioning, remove all four bootstrap variables and restart Core with `FRAMEWORK_INITIAL_ADMINISTRATOR_ENABLED=false` (or unset). The provisioner is deliberately non-idempotent; enabling it again can fail startup if the identifier is already registered.

## Database and infrastructure safety

- Flyway migrations are application-managed at startup. Back up PostgreSQL before deployment and inspect startup logs after deployment.
- These scripts never drop, truncate, reset, or restore the database.
- The scripts never change systemd unit definitions or environment files.
- The scripts never change Nginx, Cloudflare, DNS, TLS, or firewall configuration.
- Keep the current signing secret and all existing service environment variables unchanged.
- Keep at least one known-good JAR backup. Database migrations may not be reversible by restoring only the JAR; use a coordinated database recovery plan if a migration is incompatible.
