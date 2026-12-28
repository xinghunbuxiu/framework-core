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

    /**
     * 原子解析 App 私有密钥材料。句柄须为 ACTIVE 且归属须与可信 AppScope（如已绑定）及
     * {@code ownerAppCode} 一致；缺失、禁用、无归属或错主均失败关闭。
     *
     * <p>Core 实现必须在同一事务内完成归属校验和材料解析。默认实现用于保持二进制兼容，
     * 并对尚未升级的服务实现失败关闭。
     */
    default String resolvePlaintextForOwner(String secretRef, String ownerAppCode) {
        throw new UnsupportedOperationException("Owner-scoped secret resolution is not implemented");
    }

    /** 该句柄是否存在托管密文（ENV 提供方可返回 false）。 */
    boolean hasMaterial(String secretRef);

    /**
     * 仅供进程内解析无 App 归属的平台级明文。禁止经 Gate 或 HTTP 返回。
     * App 私有密钥必须使用 {@link #resolvePlaintextForOwner(String, String)}。
     * MANAGED 解开密文；ENV 读取配置的环境变量。
     */
    @Deprecated(forRemoval = false)
    default String resolvePlaintext(String secretRef) {
        throw new UnsupportedOperationException("Platform secret resolution is not implemented");
    }
}
