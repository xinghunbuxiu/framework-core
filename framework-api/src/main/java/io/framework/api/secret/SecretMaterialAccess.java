package io.framework.api.secret;

/**
 * 供 Framework Core 与已授权一等插件使用的进程内密钥句柄校验与材料解析。
 * Gate / HTTP 响应不得包含已解析的明文材料。
 *
 * <p>服务标识：{@code framework.secret.material} / 契约版本 {@code 1.0.0}。
 */
public interface SecretMaterialAccess {

    /** 句柄缺失、已禁用或格式非法时失败关闭。 */
    void assertRegistered(String secretRef);

    /**
     * 句柄须为 ACTIVE 且 {@code ownerAppCode} 精确匹配；否则失败关闭。
     * 缺失、非 ACTIVE、无归属、错主须返回同一不可用信号（禁止存在性/归属预言机）。
     */
    void assertUsableByOwnerApp(String secretRef, String ownerAppCode);

    /** 该句柄是否存在托管密文（ENV 提供方可返回 false）。 */
    boolean hasMaterial(String secretRef);

    /**
     * 仅供进程内解析明文。禁止经 Gate 或 HTTP 返回。
     * MANAGED 解开密文；ENV 读取配置的环境变量。
     */
    String resolvePlaintext(String secretRef);
}
