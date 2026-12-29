# framework-schema-history：平台迁移资源

## 职责与边界

交付平台建库与历史升级 SQL，不包含 Java 实现。内核根据数据库中的
`fw_core_schema_lineage` 选择一条迁移线路；不能将多个目录一起交给 Flyway 执行。
新库只建平台表，认证和业务插件自行携带迁移及独立历史表。

## 资源入口

| src/main/resources/db 下的目录 | 用途 |
| --- | --- |
| platform-migration | 新库平台迁移，lineage 为 platform |
| core-migration | 已使用 core 线路的数据库继续升级 |
| migration | 已使用 legacy 线路的历史数据库继续升级 |
| baseline | 专用代码生成库使用的结构快照，不是应用启动迁移目录 |

三条线路由 `CoreMigrationConfiguration` 选择，未来平台结构修改需考虑所有受支持线路。
已提交 SQL 不改写；结构变更新增前向迁移。历史文件的存在不表示运行时仍支持旧 Schema 输入。
插件接管旧表需显式声明且完整验证，不能靠本模块重新创建业务表。

## 构建与验证

仓库根目录执行 `mvn -pl framework-schema-history -am verify` 打包资源。
迁移行为与旧库接管验证在 framework-acceptance-tests，完整测试需要 Docker。
生成快照遵循数据库基线策略，禁止以修改历史 SQL 消除 checksum 冲突。

## 文档

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [数据库基线策略](../docs/database/BASELINE_POLICY.md)
