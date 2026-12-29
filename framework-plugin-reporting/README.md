# framework-plugin-reporting：报表插件

## 职责与边界

拥有报表定义、导出请求和结果执行，公开 ReportingReportAccess。
导出器、后台任务、配置和迁移属于插件；核心不持有报表业务模型。
按需消费 Organization、Storage 的公开 API，optional 编译依赖只打包各自 API 子树。

## 源码与数据

公开 API 位于 `src/main/java/io/framework/api/reporting/`，
Provider 和 internal 位于 `io.framework.reporting`。
自有表为 `fw_plugin_reporting_*`；迁移位于 `META-INF/framework/db/io.framework.reporting/`。
报表、导出、组织范围与结果存储保留 App 属主，不能通过后台任务扩大数据访问范围。

## 构建与使用

仓库根目录运行 `mvn -pl framework-plugin-reporting -am verify`；
`sh scripts/build-reporting-plugin.sh` 生成安装 JAR 与 sidecar。
安装、授权后通过 Gate 配置报表并接纳导出；启用外部存储等功能时需满足对应服务的授权与可用性。
支持的格式与输入以现行导出器和 plugin.json 为准。

## 验证与文档

本模块覆盖本地导出器、完成 runner 和 Provider；数据库、跨插件结果存储与隔离在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装与动作说明](src/main/resources/META-INF/framework/README.md)
- [存储插件](../framework-plugin-storage/README.md)
