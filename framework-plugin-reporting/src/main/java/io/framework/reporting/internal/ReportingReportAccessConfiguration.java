package io.framework.reporting.internal;

import io.framework.api.plugin.PluginServiceExport;
import io.framework.api.reporting.ReportingReportAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** reporting owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class ReportingReportAccessConfiguration {
    public static final String SERVICE_ID = ReportingReportAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = ReportingReportAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<ReportingReportAccess> reportingHostService(
            ReportingReportService implementation) {
        return new PluginServiceExport<>(
                "io.framework.reporting",
                SERVICE_ID,
                CONTRACT_VERSION,
                ReportingReportAccess.class,
                implementation);
    }
}
