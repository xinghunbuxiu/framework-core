# Framework Core 预上线 Docker 部署

本目录部署的是新的 `framework-core`，不是服务器现有的旧 `sass-framework`。两者必须隔离运行、隔离数据库和隔离 SERVICE 凭证。

## 服务器目录

```text
/data/applications/framework-core-preprod/
└── postgres/                 # PostgreSQL 16 持久化数据
```

部署文件和 JAR 由发布包提供；秘密只写入服务器上的 `.env`，不进入镜像和 Git。

## 数据库策略

新 Core 使用 `framework_core_preprod` 和独立 PostgreSQL 16 容器。服务器当前 `sass_platform` 仍被旧 Framework、点餐、HCIS 和 KMS 使用，禁止直接删除。

平台表由 Core 选择的平台 Flyway 线路创建；认证表由独立认证启动插件迁移，业务表由各业务插件迁移。
仓库只保留一份用于代码生成的 schema-only 基线：

```text
framework-schema-history/src/main/resources/db/baseline/framework-schema.sql
```

该文件由空 PostgreSQL 执行当前 Flyway 链后通过 `scripts/jooq-codegen.sh` 生成，当前包含
`fw_*` 表结构，不包含业务数据，也不包含 `flyway_schema_history`。不要在 `deploy/sql/`
或其他目录再复制一份基线；`sql/00-reset-framework-core-preprod.sql` 只是受数据库名保护的
预上线清空脚本，不是第二套 schema。

V1–V129 迁移文件暂时保留。只有在确认所有已部署数据库都已备份、可恢复并完成基线切换后，
才能通过单独的迁移压缩变更删除历史迁移；不得为了“看起来干净”直接删除已部署迁移或执行
`sass_platform` 的 DROP/CLEAN。

## 构建和部署

```bash
JAVA_HOME=/path/to/jdk-17 mvn -pl framework-core,framework-plugin-auth -am package -DskipTests
JAVA_HOME=/path/to/jdk-17 mvn -pl framework-mcp -am package -DskipTests

cp deploy/.env.example .env
# 生成并填写所有秘密；不要沿用旧 sass-framework 的 JWT/SERVICE 密钥
# 根目录 .env 已被 Git 忽略，仍应在服务器上限制为仅部署用户可读。
docker compose --env-file .env -f deploy/docker-compose.preprod.yml build
docker compose --env-file .env -f deploy/docker-compose.preprod.yml --profile mcp up -d postgres core mcp
docker compose --env-file .env -f deploy/docker-compose.preprod.yml ps
```

Core 镜像必须同时取得 Core JAR 和独立认证 JAR。Dockerfile 将后者放入
`/opt/framework/startup-plugins` 并设置 `LOADER_PATH`；缺少任一制品会使镜像构建失败。
认证实现不作为 Core 的 Maven 依赖，不能依赖本机恰好残留的插件 target 文件。

Core 预上线地址：`http://192.168.32.151:18088/`。

151 VPN 隔离测试环境通过 `FRAMEWORK_AUTH_ALLOW_PRIVATE_HTTP=true` 与
`FRAMEWORK_MCP_ALLOW_PRIVATE_HTTP=true` 显式允许 RFC1918 HTTP。该开关不会允许公网 HTTP
或普通主机名 HTTP；生产必须关闭两个开关并使用 HTTPS。MCP 仍要求准确的 OAuth resource、
Core 会在初始管理员已建立后创建 Framework MCP 内置身份，并把 SERVICE credential 写入
`${FRAMEWORK_SECRETS_DIR}/framework-mcp-service.properties`。MCP 容器只读挂载该目录；禁止把
Client ID/Secret 复制到 `.env`。Host 和 Origin 仍使用显式 allowlist，并通过 `--profile mcp` 启动。

Agent Host 首次连接所需的 RFC 7591 注册仅在测试环境通过
`FRAMEWORK_AUTH_OAUTH_DYNAMIC_REGISTRATION_ENABLED=true` 显式开启。它只登记 Public Client，
scope/resource 固定，并由数据库窗口限流；生产是否启用必须单独评审，不能沿用测试配置。

## 首次管理员

首次启动只允许使用 `FRAMEWORK_INITIAL_ADMINISTRATOR_*` 创建管理员。确认管理员登录成功后，立即把 `FRAMEWORK_INITIAL_ADMINISTRATOR_ENABLED` 改为 `false`，并从运行环境移除初始标识和密码；Compose 在 bootstrap 关闭后允许二者为空。
