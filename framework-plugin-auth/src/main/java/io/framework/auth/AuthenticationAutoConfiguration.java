package io.framework.auth;

import io.framework.api.plugin.StartupPluginDefinition;
import io.framework.api.plugin.StartupPluginReadiness;
import io.framework.auth.internal.AuthenticationActions;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.PropertySource;

/** Required startup plugin. Its absence leaves the platform's authentication ports unsatisfied. */
@AutoConfiguration(after = FlywayAutoConfiguration.class)
@PropertySource("classpath:META-INF/framework/auth-defaults.properties")
@Import(AuthenticationAutoConfiguration.Runtime.class)
public class AuthenticationAutoConfiguration {
    public static final String PLUGIN_ID = "io.framework.auth";

    @Bean
    static StartupPluginDefinition authenticationPluginDefinition() {
        return new StartupPluginDefinition(PLUGIN_ID, AuthenticationAutoConfiguration.class);
    }

    @Configuration(proxyBeanMethods = false)
    @ComponentScan(basePackageClasses = AuthenticationActions.class)
    static class Runtime {
        Runtime(StartupPluginReadiness readiness) {
            readiness.requireInitialized(PLUGIN_ID);
        }
    }
}
