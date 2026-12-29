package io.framework.core.node;

/** APP 展示与治理分类；身份模型仍统一使用 SYS/APP。 */
public enum AppKind {
    BUSINESS,
    PLATFORM_SERVICE;

    public String code() {
        return name();
    }
}
