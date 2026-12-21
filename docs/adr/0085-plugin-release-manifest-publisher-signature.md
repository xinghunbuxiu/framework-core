# ADR-0085: release-manifest 发布者 Ed25519 签名（PLUG-02 切片）

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0075, ADR-0077, ADR-0071

## 背景

ADR-0075 提供 `release-manifest.json` 的集合出处与 digest 对齐；完整性仍依赖
JAR sidecar SHA-256。运维仍缺少对「谁签发该清单」的密码学发布者证明。
完整密钥生命周期与注册表发布仍属 PLUG-02 后续；本切片只做可验证签名层。

## 决定

1. 规范旁路文件名：`release-manifest.sig`（与 `release-manifest.json` 同目录）。
2. 算法：Ed25519；签名对象为 **`release-manifest.json` 的原始文件字节**
   （不做 canonical JSON 重写）。
3. 编码：签名为单行 Base64（标准字母表，可含填充）；受信公钥为 PKCS#8/X.509
   编码的 Ed25519 公钥 Base64（Java `Ed25519` `KeyFactory` 可解析的 X.509 形式）。
4. `PluginReleaseManifestSignature.verifyIfPresent(releaseRoot, trustedPublicKeys)`：
   - **无** `.sig` → no-op（兼容未签名根）
   - **有** `.sig` 且受信公钥列表为空 → fail-closed
   - **有** `.sig` → 任一受信公钥验签成功即通过，否则 fail-closed
5. 可选配置：
   - `framework.plugin.release.trusted-ed25519-public-keys`：逗号分隔公钥 Base64
   - `framework.plugin.release.require-publisher-signature=true`：要求 `.sig` 存在且通过
6. 安装/列表路径（`FirstPartyPluginReleaseSource`）与 CI verify CLI 在
   manifest verify 之后执行签名 verify。
7. `SelectiveReleaseAssembler` **不**自动签名（无私钥进流水线）；清理目标根时删除旧 `.sig`。
8. 提供签名 CLI：`PluginReleaseManifestSignMain`（私钥仅经参数/环境传入，不入库）。

## 非目标

- 密钥轮换 UI、HSM、证书链、多签阈值
- 市场/第三方插件信任模型
- 对单个 JAR 再签一层（sidecar SHA-256 仍管单文件完整性）
- 强制所有历史 release-root 立刻带签名

## 后果

- 带 `.sig` 的根在配置了受信公钥后可证明清单发布者。
- PLUG-02 仍为 PARTIAL：受信公钥持久生命周期见 ADR-0090；远程注册表发布仍属后续。
