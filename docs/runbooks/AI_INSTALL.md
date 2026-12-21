# AI 安装（ADR-0050 / ADR-0056 / ADR-0063 / ADR-0082）

**规范文档随插件 JAR 发布（`META-INF/framework/README.md`，ADR-0069）**。
运行时：安装后经 Gate `plugin.docs.list` / `plugin.docs.get` 读取。


一等插件 `io.framework.ai`：模型目录 + 调用受理 + LOCAL 完成。

```bash
./scripts/build-ai-plugin.sh
```

Grant：`framework.ai.model` / `1.0.0`。NodeType：`APP.io.framework.ai/MODEL`。

Gate：`ai.model.list|get|create|update|disable`（update: ADR-0082）、
`ai.invocation.accept|get`。本机冒烟：`AiHostInstallPostgresTest`。
