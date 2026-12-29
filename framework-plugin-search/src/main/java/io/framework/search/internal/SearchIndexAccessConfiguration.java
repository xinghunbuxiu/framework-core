package io.framework.search.internal;

import io.framework.api.plugin.PluginServiceExport;
import io.framework.api.search.SearchIndexAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** search owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class SearchIndexAccessConfiguration {
    public static final String SERVICE_ID = SearchIndexAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = SearchIndexAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<SearchIndexAccess> searchHostService(SearchIndexService implementation) {
        return new PluginServiceExport<>(
                "io.framework.search",
                SERVICE_ID,
                CONTRACT_VERSION,
                SearchIndexAccess.class,
                implementation);
    }
}
