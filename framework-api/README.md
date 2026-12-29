# framework-api：平台公共接口

## 职责与边界

定义平台通用 Node、Gate、AppScope、Secret、插件生命周期与身份验证端口。
不包含认证实现、业务插件 API、数据库模型或 Spring 装配。插件以 provided 方式引用本库，
运行时使用平台提供的类型。业务公开接口与实现一起放在所属插件 JAR，不另建 contract 库。

## 源码入口

`src/main/java/io/framework/api/` 按 app、gate、node、plugin、secret、security 分包。
`src/main/resources/META-INF/framework/plugin.schema.json` 定义普通插件元数据格式。
接口注释需说明归属、调用失败和线程/事务边界；不能通过接口接收请求字段来冒充可信 AppScope。

## 构建与验证

在仓库根目录运行 `mvn -pl framework-api -am verify`。
接口行为和跨模块调用验证位于 framework-acceptance-tests；修改端口时同步提供方和消费方。
本库不单独启动，也不执行数据库迁移。

## 文档

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [插件编写指南](../docs/PLUGIN_AUTHORING.md)
