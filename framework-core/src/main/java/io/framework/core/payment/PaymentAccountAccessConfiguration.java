package io.framework.core.payment;

/**
 * 收款账户 Host store SPI 标识。
 * 实际注册由 {@link io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle}
 * 在归属插件 ACTIVE 时完成。
 */
public final class PaymentAccountAccessConfiguration {
    public static final String SERVICE_ID = "framework.payment.account";
    public static final String CONTRACT_VERSION = "1.0.0";

    private PaymentAccountAccessConfiguration() {}
}
