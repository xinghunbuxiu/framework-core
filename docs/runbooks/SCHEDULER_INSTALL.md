# 安装 Scheduler

**规范文档随插件 JAR 发布（`META-INF/framework/README.md`，ADR-0069）**。
运行时：安装后经 Gate `plugin.docs.list` / `plugin.docs.get` 读取。


可信一等插件 `io.framework.scheduler` 贡献：

- `APP.io.framework.scheduler/JOB`

Actions：`scheduler.job.list|get|create|update|disable`（ADR-0036/0076）。

可选 create 字段（ADR-0043）：`fireEventTypeId`、`firePayload` — 设置后，
Host runner 在到期触发时写入 Event Center outbox 行（若 `io.framework.event`
为 ACTIVE）；否则该次运行记为 `FAILED`。无 Scheduler→Event JAR 依赖。

安装后 grant Host SPI `framework.scheduler.job` / `1.0.0`。

## 打包

```sh
sh scripts/build-scheduler-plugin.sh /path/to/release-root
```

## 预创建 NodeType

`core.node-type.create`，namespace `APP.io.framework.scheduler`，code `JOB`。

## 安装

经 `SYS/PLUGIN`（`plugin.installation.install`），`pluginId=io.framework.scheduler`。

参见 ADR-0031/0036/0043。
