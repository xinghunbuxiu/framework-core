package io.framework.core.plugin;

import io.framework.api.plugin.StartupPluginDefinition;
import io.framework.api.plugin.StartupPluginReadiness;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Applies one initialization barrier to every declared startup plugin, without provider-specific
 * configuration.
 */
@Configuration(proxyBeanMethods = false)
public class StartupPluginConfiguration {
    @Bean
    static BeanFactoryPostProcessor startupPluginBeanDependencies() {
        return factory -> {
            for (String name :
                    factory.getBeanNamesForType(StartupPluginDefinition.class, false, false)) {
                if (factory.containsBeanDefinition(name)
                        && factory.getBeanDefinition(name).getFactoryBeanName() != null)
                    throw new IllegalStateException(
                            "Startup plugin declarations must use a static factory or a standalone definition");
            }
            var declarations = factory.getBeansOfType(StartupPluginDefinition.class, false, false);
            if (declarations.isEmpty()) return;
            String[] readiness =
                    factory.getBeanNamesForType(StartupPluginReadiness.class, false, false);
            if (readiness.length != 1)
                throw new IllegalStateException(
                        "Exactly one startup-plugin initialization boundary is required");
            List<String> packages =
                    declarations.values().stream()
                            .map(definition -> definition.resourceOwner().getPackageName() + ".")
                            .toList();
            for (String name : factory.getBeanDefinitionNames()) {
                if (declarations.containsKey(name) || readiness[0].equals(name)) continue;
                var definition = factory.getBeanDefinition(name);
                String owner = definition.getBeanClassName();
                if (owner == null && definition.getFactoryBeanName() != null)
                    owner =
                            factory.getBeanDefinition(definition.getFactoryBeanName())
                                    .getBeanClassName();
                if (owner != null && packages.stream().anyMatch(owner::startsWith)) {
                    Set<String> dependencies = new LinkedHashSet<>();
                    if (definition.getDependsOn() != null)
                        dependencies.addAll(List.of(definition.getDependsOn()));
                    dependencies.add(readiness[0]);
                    definition.setDependsOn(dependencies.toArray(String[]::new));
                }
            }
        };
    }
}
