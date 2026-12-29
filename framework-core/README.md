# framework-core：可执行启动装配

## 职责与边界

本模块提供 FrameworkCoreApplication、运行配置和可执行 JAR 装配。
通用平台实现位于 framework-kernel；认证实现位于独立启动插件 framework-plugin-auth。
本模块不放业务服务、插件实现或业务插件依赖。入口类少是有意的职责收敛，不代表平台只有一个类。

## 目录与配置

`src/main/java/io/framework/core/FrameworkCoreApplication.java` 是启动入口；
`src/main/resources/application.yml` 管理平台运行配置。认证默认配置由认证插件拥有。
数据库、签名密钥、Gate audience、域名和首次管理员引导配置见部署手册。

## 构建与使用

在仓库根目录构建 Core 和独立认证制品：

```bash
mvn -pl framework-core,framework-plugin-auth -am verify
mkdir -p /absolute/deployment/startup-plugins
cp framework-plugin-auth/target/framework-plugin-auth-0.1.0-SNAPSHOT.jar /absolute/deployment/startup-plugins/
LOADER_PATH=/absolute/deployment/startup-plugins java -jar framework-core/target/framework-core-0.1.0-SNAPSHOT.jar
```

示例路径需替换为可信部署目录，并先按部署手册设置环境。Core 使用 PropertiesLauncher 加载启动插件；
缺少认证实现或初始化失败即拒绝启动。启动插件与 Core 成对部署和回滚，不能通过普通插件动作热卸载认证。
业务插件通过校验后的制品安装，不要求重新编译 Core。

## 验证与文档

模块构建验证启动装配；真实进程启动、身份、授权与插件生命周期测试在 framework-acceptance-tests。
生产部署不由测试命令自动执行。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [部署手册](../docs/runbooks/CORE_V1_DEPLOYMENT.md)
- [首次管理员引导](../docs/runbooks/FIRST_PLATFORM_ADMINISTRATOR.md)
