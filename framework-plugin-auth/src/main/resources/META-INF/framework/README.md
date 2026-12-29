# 认证基础插件

独立 JAR 拥有登录、凭据、会话、Token、OAuth 和认证迁移。由可信部署在启动时装载，不能普通热卸载。
核心仅消费通用认证端口，不依赖本插件实现；平台授权与 App 隔离仍由核心执行。

## 构建与部署

仓库根目录执行 `mvn -pl framework-plugin-auth -am verify`，将生成的插件 JAR
放入受保护的启动插件目录，并在 Core 进程设置 `LOADER_PATH`。
同时配置数据库、签名密钥、issuer、Gate audience 等运行环境。
systemd 服务必须在服务配置中显式设置加载路径，不能依赖部署脚本的环境继承。
缺少认证实现时 Core 拒绝启动，不使用普通 plugin.install/uninstall 流程管理本插件。

## 数据与扩展

迁移位于本包 `db/io.framework.auth/`，自有表为 `fw_auth_*`，使用独立迁移历史。
`fw_identity_state` 是平台提供的只读/加锁投影，不是本插件可修改的业务表。
登录方式实现 `io.framework.api.auth.HumanLoginMethod`；当前交付 password，
邮箱/短信发送和验证码登录业务尚未实现，扩展需显式部署。

源码仓库中的模块根 README.md、CODE_BASELINE.md 与 docs/runbooks/CORE_V1_DEPLOYMENT.md
提供维护边界和完整部署步骤；这些仓库文档不是此 JAR 的资源路径。
