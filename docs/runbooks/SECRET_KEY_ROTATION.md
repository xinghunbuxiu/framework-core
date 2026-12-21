# Secret Center 密钥轮换（ADR-0120）

单实例 Framework 托管密文（AES-256-GCM）的密钥轮换步骤。主密钥只来自部署配置，
不得写入数据库、日志或普通配置导出。

## 前置

- 已部署活动密钥：`FRAMEWORK_SECRET_MATERIAL_MASTER_KEY` + `FRAMEWORK_SECRET_MATERIAL_KEY_VERSION`
- 旧密钥仍可通过 `framework.secret-material.previous-keys.<oldVersion>` 加载
- 操作主体：HUMAN Platform Administrator（Gate）

## 步骤

1. **部署新活动密钥**，同时把旧活动密钥保留在 `previous-keys`：
   ```yaml
   framework:
     secret-material:
       key-version: v2
       master-key: ${FRAMEWORK_SECRET_MATERIAL_MASTER_KEY}   # 新密钥
       previous-keys:
         v1: ${FRAMEWORK_SECRET_MATERIAL_PREVIOUS_KEY_V1}   # 旧密钥
   ```
2. **重启**单实例 Core，确认进程启动成功（未知/非法密钥配置会 fail-closed 拒绝启动）。
3. Gate `secret.key-ring.status`：确认 `activeKeyVersion=v2`，`knownKeyVersions` 含 `v1`/`v2`，
   查看 `materialsPendingReencrypt`。
4. 抽样：对仍为 `v1` 的句柄做进程内 resolve（插件/运维诊断），确认旧密文可读。
5. Gate `secret.material.reencrypt`：查看 `reencrypted` / `failed`。可重复执行直至
   `materialsPendingReencrypt=0` 且 `failed=0`。
6. **验证**：新 `secret.material.put` 写入的 `key_version` 为活动版本；历史句柄仍可 resolve。
7. 仅在步骤 5–6 成功后，才从配置移除 `previous-keys` 中的旧版本并再次重启。
   **禁止**在 `materialsPendingReencrypt>0` 或未验证可解密时删除旧密钥。

## 失败处理

| 现象 | 处理 |
|---|---|
| 启动失败：master-key / key-version 非法 | 修正部署密钥配置后重启 |
| resolve：Unknown keyVersion | 把缺失版本加回 `previous-keys` 后重启 |
| resolve：decryption failed | 密钥与密文不匹配或密文损坏；勿删除任何密钥；按 ref 排查 |
| reencrypt `failed>0` | 保留旧密钥；修复后再次调用 reencrypt（幂等） |

## 非目标

- 不自动定时轮换
- 不把密钥材料返回 Gate
- 不做多实例密钥同步
