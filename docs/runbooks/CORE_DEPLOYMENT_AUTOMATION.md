# Framework Core deployment automation

These scripts automate deployment of the Core JAR on a Linux server managed by systemd. They intentionally do not configure Nginx, Cloudflare, DNS, firewall rules, database credentials, or the systemd unit itself.

## One-time server setup

1. Clone the repository into a dedicated deployment checkout on the Core server.
2. Ensure the dedicated checkout is root-owned (the scripts run Git and Maven as root) and that `main` is clean.
3. Install the required Java 17, Maven, Git, curl, and systemd tools.
4. Confirm the existing Core service is a systemd unit whose `ExecStart` directly references the deployed executable JAR.
5. Copy `scripts/deploy/core-deploy.conf.example` to `/etc/framework/core-deploy.conf` and set the actual service unit name, local application URL, and backup directory. Do not guess the service name. Protect the file with root ownership and mode 0600.
6. Ensure the service account can read the deployed JAR and the operator can write the deployment and backup directories.

The deploy script discovers the JAR path from the configured systemd unit's actual `ExecStart`. If it cannot prove the target path, it stops without changing files.

## Normal deployment

From the clean repository checkout:

~~~bash
sudo bash scripts/deploy/deploy-core.sh
~~~

The script requires the checkout to be on `main` with no local changes. It fast-forward updates from `origin/main`, builds with Maven, backs up the currently deployed JAR, atomically replaces it, restarts the configured service, and checks the application endpoint. Build or readiness failure prevents success reporting; restart/readiness failure restores the previous JAR and attempts to restart it.

The default readiness probe sends GET to `/auth/human/login` and accepts HTTP 400, 401, 405, or 422 as evidence that the application route is responding. Set an endpoint and accepted status codes appropriate to the deployed Core version in the protected config file.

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
