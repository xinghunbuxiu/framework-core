package io.framework.payment.internal;

import io.framework.api.payment.PaymentAccountAccess;
import io.framework.api.plugin.PluginServiceExport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** payment owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class PaymentAccountAccessConfiguration {
    public static final String SERVICE_ID = PaymentAccountAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = PaymentAccountAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<PaymentAccountAccess> paymentHostService(
            PaymentAccountService implementation) {
        return new PluginServiceExport<>(
                "io.framework.payment",
                SERVICE_ID,
                CONTRACT_VERSION,
                PaymentAccountAccess.class,
                implementation);
    }
}
