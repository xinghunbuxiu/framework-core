# Reporting 安装（ADR-0049 / ADR-0055 / ADR-0062 / ADR-0081）

**规范文档随插件 JAR 发布（`META-INF/framework/README.md`，ADR-0069）**。
运行时：安装后经 Gate `plugin.docs.list` / `plugin.docs.get` 读取。


一等插件 `io.framework.reporting`：报表目录 + 导出受理 + LOCAL 完成。

```bash
./scripts/build-reporting-plugin.sh
```

Grant：`framework.reporting.report` / `1.0.0`。NodeType：`APP.io.framework.reporting/REPORT`。

Gate：`reporting.report.list|get|create|update|disable`（update: ADR-0081）、
`reporting.export.accept|get`。本机冒烟：`ReportingHostInstallPostgresTest`。
