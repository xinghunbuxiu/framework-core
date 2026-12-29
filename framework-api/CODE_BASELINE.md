---
document_type: module_code_baseline
schema_version: 1
module: framework-api
role: contracts
status: active
allowed_internal_dependencies: []
standards: ../docs/engineering/CODE_STANDARDS.md
---

# framework-api 代码基线

## 职责与扩展入口

仅平台通用 Node/Gate/AppScope/Secret/Plugin API，以及身份校验、事务内 App 主体校验、系统贡献和启动就绪端口。
邮箱/短信等登录方式 SPI 与凭据 DTO 归认证插件，不进入本模块。
业务能力通过安装独立插件 JAR 扩展，不加入本模块源码或生产依赖。

## 依赖与边界

无内部模块依赖，不依赖 Spring、jOOQ 或数据库实现。只定义平台通用端口与值类型；业务接口属于各自插件 JAR。

## 数据与生命周期不变量

本库不持久化数据、不执行迁移。接口注释说明身份/owner 的可信来源、调用失败及并发边界。
公开值类型防御性复制集合；AppScope 的进入、恢复与清理必须有行为测试。

## 契约与迁移

只发布现行平台契约；接口修改同步所有实现、调用方和行为测试，不增加插件私有模型或兼容别名。

## 验证

`mvn -pl framework-api -am verify`；跨模块验收显式包含 framework-core 和 framework-acceptance-tests。
`mvn validate` 检查统一 Java 格式、命名与复杂度；`mvn spotless:apply` 修正手写源码排版。
运行规范门禁及 git diff --check；记录未执行的数据库/并发测试，不能把跳过计为通过。
