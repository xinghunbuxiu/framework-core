# framework-plugin-scheduler：调度插件

## 职责与边界

拥有调度任务定义、触发执行和任务 runner，公开 SchedulerJobAccess。
调度属于可安装业务能力，线程、配置和迁移均随插件交付，不进入核心。
按需消费 Event 公开 API；optional 编译依赖仅携带其 API，不带入 Event 的实现与配置。

## 源码与数据

公开 API 位于 `src/main/java/io/framework/api/scheduler/`，
Provider 和 internal 位于 `io.framework.scheduler`。
自有表为 `fw_plugin_scheduler_*`；迁移位于 `META-INF/framework/db/io.framework.scheduler/`。
任务认领和执行写回保持 owner、版本及状态条件；停止接纳并排空 runner 后才释放插件服务。

## 构建与使用

仓库根目录运行 `mvn -pl framework-plugin-scheduler -am verify`；
`sh scripts/build-scheduler-plugin.sh` 生成安装 JAR 与 sidecar。
制品安装后按 Manifest 与所用功能授予服务权限；目录可见不代表允许执行目标动作。
任务参数和支持的动作以随包 plugin.json 为准。

## 验证与文档

本模块覆盖 Provider 与 SchedulerJobRunner；真实数据库、认领和跨插件投递在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装与动作说明](src/main/resources/META-INF/framework/README.md)
- [事件插件](../framework-plugin-event/README.md)
