# Runbook / Handoff: 生产 App Manifest Resolver（EXTERNAL-BLOCKED）

- Relates: ADR-0010, ADR-0110, DELIVERY APP-01
- Audience: Framework + `ai_business` / 资产注册中心对接方

## Status

**EXTERNAL-BLOCKED**（本仓库）。Framework 侧端口与鉴权强制已 DONE；
开发/隔离环境用沙箱（ADR-0110）。**不得**在本仓库伪造生产 registry。

阻塞：`ai_business`（或权威 App 资产中心）尚无「按 Framework App Node 解析当前已发布
不可变 Manifest」的生产读 API / 持久化 AssetRepository。

## Framework 已具备

| 项 | 位置 |
|----|------|
| 端口 | `io.framework.api.app.AppManifestResolver#resolveCurrent(UUID appNodeId)` |
| 投影 | `AppManifestSnapshot(appNodeId, version, permissions, sha256)` |
| 强制 | 请求/审批/运行时：当前 snapshot 声明 action；grant 绑定 version+hash |
| 无 Bean | App 相关 Gate → **503** `APP_MANIFEST_RESOLVER_UNAVAILABLE`（fail closed） |
| 沙箱 | `framework.auth.app-manifest-sandbox.enabled=true`（**禁止生产**） |

`permissions[]` = **精确** Gate action id（无通配）。SHA-256 = 64 位小写 hex。

## 对方需交付（最小契约）

权威源对给定 **Framework `SYS/APP` Node id** 返回**当前已发布**版本投影（非草稿、非过期）：

```json
{
  "appNodeId": "uuid",
  "version": "1.2.3",
  "permissions": ["organization.unit.list", "storage.object.put"],
  "sha256": "64 lowercase hex of canonical published bytes"
}
```

语义要求（ADR-0010）：

1. 源真实性与 App 绑定由适配器校验；Framework **不**缓存。
2. 新版本发布后旧 grant（旧 version/hash）立即失效。
3. 无已发布 Manifest → 适配器返回 empty；Framework → **403**。
4. 调用方不得用请求体里的 version/permissions 冒充已发布状态。

HTTP 形状（建议，待 `ai_business` 定稿可微调）：

- `GET {base}/v1/apps/{appNodeId}/manifest/current`
- 鉴权：机器身份（mTLS / 服务令牌），非终端用户 Bearer
- `404` / empty → Framework empty → 403；上游 5xx → Framework 502

## Framework 适配器落地条件（本仓库后续切片）

当上述读 API 在目标环境可用且契约冻结后，本仓库再实现例如：

- `HttpAppManifestResolver` + `framework.auth.app-manifest.production.*` 配置
- 与沙箱互斥：生产 profile **禁止** `app-manifest-sandbox.enabled`
- 单元：WireMock 契约；集成：指向隔离 registry 冒烟

在此之前：**不**合并生产适配器，保持 fail closed。

## 运维检查

1. 生产：确认沙箱开关关闭；确认未误配假 resolver。
2. 隔离验收：可用沙箱；见 `APP_AUTHORING.md` / `ISOLATED_TEST_ENVIRONMENT_PACKAGE.md`。
3. 跨仓：跟踪 `ai_business` AssetRepository + published-version read。
