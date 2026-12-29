# framework-plugin-search：检索插件

## 职责与边界

拥有索引配置、查询接纳和结果执行，公开 SearchIndexAccess。
查询执行器和索引表归插件，不在核心维护索引类型或组织数据范围实现。
按需消费 Organization 的公开目录 API，optional 编译依赖只携带公开 API。

## 源码与数据

公开 API 位于 `src/main/java/io/framework/api/search/`，
Provider 和 internal 位于 `io.framework.search`。
自有表为 `fw_plugin_search_*`；迁移位于 `META-INF/framework/db/io.framework.search/`。
查询记录、索引访问和结果写回保持 owner；业务过滤与分页顺序不能让其他 App 的数据进入结果。

## 构建与使用

仓库根目录运行 `mvn -pl framework-plugin-search -am verify`；
`sh scripts/build-search-plugin.sh` 生成安装 JAR 与 sidecar。
通过通用安装和授权启用，索引配置与查询输入以随包 plugin.json 为准。
外部搜索引擎能力需由实际执行器与配置提供，不能从模块名推断已接入特定引擎。

## 验证与文档

本模块覆盖 QueryExecutor、完成 runner 和 Provider；真实安装、数据库查询与隔离在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装与动作说明](src/main/resources/META-INF/framework/README.md)
- [组织目录插件](../framework-plugin-organization/README.md)
