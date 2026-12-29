# framework-plugin-storage：存储插件

## 职责与边界

拥有存储 Provider、对象元数据、上传、预签名访问与待确认对象清理。
StorageObjectAccess 与实现同 JAR；LOCAL/S3 配置属于插件，不在核心登记存储 provider。
按需消费 Integration 的公开连接查询/目录 API，不导入其实现或读取其表。
对应编译依赖是 optional，只打包公开 API 子树；服务使用仍需运行时授权。

## 源码与数据

公开 API 位于 `src/main/java/io/framework/api/storage/`，
Provider 和 internal 位于 `io.framework.storage`。
自有表为 `fw_plugin_storage_*`；迁移位于 `META-INF/framework/db/io.framework.storage/`。
对象读写、分页、默认 Provider 和清理写回保留 owner，Secret 由平台按属主解析。
本地文件和 S3 内容由实际存储端保存，不能只备份数据库就宣称对象内容已恢复。

## 构建与使用

StorageObjectService 负责对象内容与公开事务入口；StorageProviderStore
负责 Provider 配置、默认选择和同 owner 的集成连接解析。

仓库根目录运行 `mvn -pl framework-plugin-storage -am verify`；
`sh scripts/build-storage-plugin.sh` 生成安装 JAR 与 sidecar。
通过制品安装和服务授权启用；S3 连接与 Secret 配置见随包说明。
停用/卸载先排空调用和清理任务，不自动删除持久数据。

## 验证与文档

本模块含本地 Blob、对象规则、凭据和清理 runner 测试；MinIO 测试需要 Docker。
真实制品、数据库和跨 App 行为在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装与动作说明](src/main/resources/META-INF/framework/README.md)
- [集成插件](../framework-plugin-integration/README.md)
