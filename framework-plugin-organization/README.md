# framework-plugin-organization：组织目录插件

## 职责与边界

管理组织单元层级、成员绑定和数据范围声明，提供 OrganizationDirectoryAccess。
组织、门店等业务结构由本插件拥有，不嵌入平台 Node 或其他插件的数据模型。
平台 Node 绑定与关系物化通过公开端口完成，不直接访问内核表。

## 源码与数据

公开 API 位于 `src/main/java/io/framework/api/organization/`，
Provider 与 internal 实现位于 `io.framework.organization`。
自有表为 `fw_plugin_organization_*`；迁移位于 `META-INF/framework/db/io.framework.organization/`。
单元、成员、分页和父子关系均受 AppScope 限制；数据范围声明不替代 Gate 授权。

## 构建与使用

仓库根目录执行 `mvn -pl framework-plugin-organization -am verify`；
`sh scripts/build-organization-plugin.sh` 生成可安装制品与 sidecar。
安装前按随包说明准备 NodeType，经通用安装与授权流程启用能力。
父子平台关系物化需要两端 Node 就绪，不能把业务层级直接视为平台权限。

## 验证与文档

本模块覆盖层级规则、代码与 Provider；数据库安装、层级并发和隔离测试在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装与动作说明](src/main/resources/META-INF/framework/README.md)
- [目录安装手册](../docs/runbooks/ORGANIZATION_DIRECTORY_INSTALL.md)
