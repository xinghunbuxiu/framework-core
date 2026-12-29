# framework-plugin-workflow：流程插件

## 职责与边界

拥有流程定义、实例、步骤、人工作业及超时/完成执行，公开 WorkflowDefinitionAccess。
流程状态机、执行器和表属于插件，不把应用产品流程写入核心。
按需消费 Messaging 公开 API；optional 编译依赖不带入消息插件实现。

## 源码与数据

公开 API 位于 `src/main/java/io/framework/api/workflow/`，
Provider 和 internal 位于 `io.framework.workflow`。
自有表为 `fw_plugin_workflow_*`；迁移位于 `META-INF/framework/db/io.framework.workflow/`。
实例启动、任务完成/拒绝、超时和后台写回都保留 owner 与状态条件，不能全局按任务 ID 修改。

## 构建与使用

仓库根目录运行 `mvn -pl framework-plugin-workflow -am verify`；
`sh scripts/build-workflow-plugin.sh` 生成安装 JAR 与 sidecar。
安装并授权后创建流程定义，再通过 Gate 启动实例和操作任务。
支持的步骤和任务输入以当前契约为准，目录发现不授予流程操作权限。

## 验证与文档

本模块覆盖执行引擎、完成/超时 runner 和 Provider；数据库状态迁移、幂等与隔离在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装与动作说明](src/main/resources/META-INF/framework/README.md)
- [消息插件](../framework-plugin-messaging/README.md)
