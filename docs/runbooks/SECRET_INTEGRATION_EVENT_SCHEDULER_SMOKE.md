# Smoke checklist — Secret / Integration / Event / Scheduler

集中联调清单（本机无 Docker 时，Postgres/Testcontainers 用例改在 CI 或测试主机跑）。

## 0. 制品

```sh
sh scripts/build-integration-plugin.sh /var/framework/plugin-releases
sh scripts/build-event-plugin.sh /var/framework/plugin-releases
sh scripts/build-scheduler-plugin.sh /var/framework/plugin-releases
```

Core 需开启 plugin runtime，并配置 `framework.plugin.release-root` 指向上述目录。

## 1. 迁移与启动

- Flyway 含 `V53`（Secret）与 `V54`（plugin CONNECTION）
- 生产设置 `FRAMEWORK_SECRET_MATERIAL_MASTER_KEY`（base64 32 字节）
- 启动后确认 Gate 已注册 `SYS/SECRET` 动作

## 2. Secret Center（`SYS/SECRET`）

1. 管理员 HUMAN 调用 `secret.ref.register`（`secret:<id>` + `usageType=INTEGRATION` + `ownerAppCode`）
2. `secret.material.put` 上传明文；响应只有元数据，`hasMaterial=true`
3. `secret.ref.list` / `secret.ref.get` 确认无明文回传

## 3. Integration Center

1. 预创建 NodeType：`APP.io.framework.integration/CONNECTOR`、`CONNECTION`
2. `plugin.installation.install` → `io.framework.integration`
3. `integration.connector.list` 可见 `http.rest`
4. `integration.connection.create`（`secretRef` + 同 `ownerAppCode`）
5. list/get → update → delete（revision）；全程无密钥明文

## 4. Event Center stub

1. 预创建 `APP.io.framework.event/CATALOG`
2. install `io.framework.event`
3. `event.type.list` / `event.publish` → `accepted=true`（无投递）

## 5. Scheduler stub

1. 预创建 `APP.io.framework.scheduler/JOB`
2. install `io.framework.scheduler`
3. `scheduler.job.list` / `get` 可见 fixture

## 6. CI / 有 Docker 时补跑

```sh
mvn test
```

重点：`SecretCenterPostgresTest`、`IntegrationCenterHostInstallPostgresTest` 及既有 `*PostgresTest`。
