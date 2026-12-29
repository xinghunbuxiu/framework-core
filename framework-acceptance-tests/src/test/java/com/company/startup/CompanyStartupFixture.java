package com.company.startup;

import io.framework.api.plugin.StartupPluginDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Test fixture owned by an independently named company package. */
@Configuration(proxyBeanMethods = false)
public class CompanyStartupFixture {
    public static final java.util.concurrent.atomic.AtomicBoolean SCHEMA_READY =
            new java.util.concurrent.atomic.AtomicBoolean();

    @Bean
    static StartupPluginDefinition companyStartupDefinition() {
        return new StartupPluginDefinition("company.startup", CompanyStartupFixture.class);
    }

    @Bean
    CompanyRuntime companyRuntime() {
        if (!SCHEMA_READY.get())
            throw new IllegalStateException("Runtime initialized before its schema");
        return new CompanyRuntime();
    }

    public static final class CompanyRuntime {}
}
