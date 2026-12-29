# framework-test-plugin：诊断插件样例

## 职责与边界

无状态测试插件，通过 FrameworkPluginProvider 声明 `framework.test.echo`，
用于检验制品扫描、加载、Gate 调用和卸载。仅依赖平台公共 API，不包含 Spring、数据库或业务能力。
它不是认证插件，也不应启用在生产部署。

## 源码与使用

`src/main/java/` 包含 Provider，`src/main/resources/META-INF/` 包含发现声明和插件元数据。
在隔离环境显式启用 `framework-test-fixture` profile 后按测试环境手册安装制品；
不在普通启动配置中自动暴露 echo。

## 构建与验证

仓库根目录运行 `mvn -pl framework-test-plugin -am verify`。
`sh scripts/build-test-plugin.sh` 同时输出 JAR 与 SHA-256 sidecar，路径由脚本输出。
加载与调用验收在 framework-acceptance-tests。

## 文档

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [插件随包说明](src/main/resources/META-INF/framework/README.md)
- [隔离测试环境](../docs/FRAMEWORK_TEST_ENVIRONMENT.md)
