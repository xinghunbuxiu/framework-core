# framework-persistence：平台数据库模型

## 职责与边界

提供平台表的 jOOQ 生成模型，仅供内核使用。不实现仓库、业务服务或数据库迁移。
`fw_authz_*` 是平台授权审计；`fw_auth_*` 凭据/会话模型归认证插件，
`fw_plugin_<domain>_*` 业务模型归对应插件，均不得生成到本库。

## 源码入口

`src/main/java/io/framework/core/jooq/` 保存提交到仓库的生成代码。
生成配置位于本模块 pom.xml 的 jooq-codegen profile；不要手改生成类。
默认编译使用已提交模型，不需要为代码生成连接数据库。

## 构建与验证

仓库根目录运行 `mvn -pl framework-persistence -am verify`。
需要更新模型时，在专用、可重建的 PostgreSQL 库上运行
`sh scripts/jooq-codegen.sh`；该脚本也生成认证插件自己的模型。
使用前阅读脚本的连接配置与数据库基线说明，不指向生产库。

## 文档

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [数据库基线策略](../docs/database/BASELINE_POLICY.md)
