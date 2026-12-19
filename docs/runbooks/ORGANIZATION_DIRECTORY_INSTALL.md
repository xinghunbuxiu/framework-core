# Organization Directory 安装（ADR-0032）

**规范文档随插件 JAR 发布（`META-INF/framework/README.md`，ADR-0069）**。
运行时：安装后经 Gate `plugin.docs.list` / `plugin.docs.get` 读取。


一等插件 `io.framework.organization`：商户 / 组织 / 门店目录。

## 1. 打包

```bash
./scripts/build-organization-plugin.sh
```

将 JAR + `.sha256` 放入 `framework.plugin.release-root`。

## 2. Host 配置

与 Integration 相同：启用 plugin、配置 staging/artifact-store/release-root、`framework-api-version`。

插件 ACTIVE 后 Host 注册 `framework.organization.directory`；管理员再 grant `/ 1.0.0`（禁用时注销注册）。

## 3. 预创建 NodeType

命名空间 `APP.io.framework.organization`，code `DIRECTORY`（插件 Gate 贡献点）。

若单位要绑定 Framework Node 并参与支付 USES 物化（ADR-0045/0057）或父边
CONTAINS 物化（ADR-0074），另建 `APP.io.framework.organization/UNIT`，outgoing
规则示例：

```json
{
  "schemaVersion": 2,
  "outgoing": [
    {
      "type": "USES",
      "targetTypes": ["APP.io.framework.payment/ACCOUNT"],
      "cardinality": "MANY_TO_MANY",
      "uniqueness": "GLOBAL",
      "allowSelf": false,
      "acyclic": false,
      "declarerPolicy": "PLATFORM_ONLY"
    },
    {
      "type": "CONTAINS",
      "targetTypes": ["APP.io.framework.organization/UNIT"],
      "cardinality": "ONE_TO_MANY",
      "uniqueness": "GLOBAL",
      "allowSelf": false,
      "acyclic": true,
      "declarerPolicy": "PLATFORM_ONLY"
    }
  ]
}
```

父子均绑定 `frameworkNodeId` 后，`bind-node` 按 ADR-0106 **自动**物化
`CONTAINS`（child 行记 `parentRelationId`）。显式
`organization.unit.materialize-parent-relation` 仅作修复/重物化。
`clear-node` / `disable` 会幂等 revoke 该镜像。

## 4. 安装与授权

1. `plugin.installation.install` — `io.framework.organization` / `0.1.0-SNAPSHOT`
2. Grant SPI + App action requests，针对：
   - `organization.unit.list` / `get` / `create` / `update` / `disable`
   - `organization.unit.bind-node` / `clear-node` / `materialize-parent-relation`（按需）
3. App **不会**因注册自动看到树；须审批后的 `APP.GRANTS_ACTION`。

## 5. 层级

| 父 | 可挂 |
|---|---|
| （根，无 parent） | MERCHANT |
| MERCHANT | MERCHANT / ORGANIZATION / STORE / CENTRAL_WAREHOUSE / CENTRAL_KITCHEN |
| ORGANIZATION | ORGANIZATION / STORE / CENTRAL_WAREHOUSE / CENTRAL_KITCHEN |
| STORE / CENTRAL_WAREHOUSE / CENTRAL_KITCHEN | ORGANIZATION |

有活跃子节点时不可 disable 父节点。
