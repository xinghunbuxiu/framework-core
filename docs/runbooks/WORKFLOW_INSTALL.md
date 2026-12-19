# Workflow 安装（ADR-0047 / ADR-0053 / ADR-0060 / ADR-0079）

**规范文档随插件 JAR 发布（`META-INF/framework/README.md`，ADR-0069）**。
运行时：安装后经 Gate `plugin.docs.list` / `plugin.docs.get` 读取。


一等插件 `io.framework.workflow`：定义目录 + 实例受理 + LOCAL 完成。

```bash
./scripts/build-workflow-plugin.sh
```

Grant：`framework.workflow.definition` / `1.0.0`。NodeType：`APP.io.framework.workflow/DEFINITION`。

Gate：`workflow.definition.list|get|create|update|disable`（update: ADR-0079）、
`workflow.instance.start|get`。本机冒烟：`WorkflowHostInstallPostgresTest`。
