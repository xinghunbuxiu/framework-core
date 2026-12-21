# ADR-0120: Secret Center — Key Ring 与密钥轮换

- Status: Accepted
- Date: 2026-12-21
- Decision owners: Framework Core
- Relates to: ADR-0028

## Context

ADR-0028 引入 AES-256-GCM 托管密文，数据模型已有 `keyVersion`，但运行时只持有单一
“当前主密钥”，解密未按记录版本选钥，也无法在轮换后继续读取历史密文。

单实例交付需要可验证的 Key Ring：活动密钥写新密文，历史密钥仅解密，轮换可中断续跑，
未知版本 fail-closed；禁止在未验证可解密前删除旧密钥。

## Decision

1. 引入受控 Key Ring（部署配置，不入库）：
   - `framework.secret-material.master-key` + `key-version` = **活动密钥**（新 seal）
   - `framework.secret-material.previous-keys.<version>` = 历史密钥（仅 open）
   - 未知 `keyVersion`、缺失密钥、损坏密文 / nonce / tag → 明确失败，不得伪成功
2. `SecretMaterialCrypto.open(cipher, nonce, keyVersion)` **必须**按记录 `keyVersion`
   选钥；`seal` 始终写入活动版本。
3. Gate（HUMAN Platform Administrator）：
   - `secret.key-ring.status` — 活动版本、已知版本标签、待重加密条数（无密钥材料）
   - `secret.material.reencrypt` — 将非活动版本密文解密后以活动密钥重加密并逐条持久化；
     可重复执行；单条失败计入 `failed` 且不中断其余条目
4. 轮换运维顺序：部署活动密钥 + 保留旧密钥于 `previous-keys` → 验证
   `key-ring.status` / 抽样 resolve → 执行 `reencrypt` 至 `materialsPendingReencrypt=0`
   → 确认后再从配置移除旧密钥。
5. 主密钥仅来自部署密钥管理配置；不得写入数据库、日志或普通配置导出。

## Non-goals

- HSM / 外部 KMS 自动拉钥
- 多实例协调的密钥分发
- Gate 暴露任何明文或密钥材料
- 自动定时轮换（本切片为显式运维触发）

## Consequences

- 旧版本密文在轮换前后均可读取（只要对应密钥仍在 Key Ring）。
- 轮换后新写入使用活动版本；中断后可安全续跑 reencrypt。
- 错误版本或错误密钥明确失败。
