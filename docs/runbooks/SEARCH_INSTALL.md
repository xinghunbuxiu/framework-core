# Search 安装（ADR-0048 / ADR-0054 / ADR-0061 / ADR-0080）

**规范文档随插件 JAR 发布（`META-INF/framework/README.md`，ADR-0069）**。
运行时：安装后经 Gate `plugin.docs.list` / `plugin.docs.get` 读取。


一等插件 `io.framework.search`：索引目录 + 查询受理 + LOCAL 完成。

```bash
./scripts/build-search-plugin.sh
```

Grant：`framework.search.index` / `1.0.0`。NodeType：`APP.io.framework.search/INDEX`。

Gate：`search.index.list|get|create|update|disable`（update: ADR-0080）、
`search.query.accept|get`。本机冒烟：`SearchHostInstallPostgresTest`。
