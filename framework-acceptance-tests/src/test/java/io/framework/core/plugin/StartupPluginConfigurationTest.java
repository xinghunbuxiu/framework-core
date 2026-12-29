package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.startup.CompanyStartupFixture;
import io.framework.api.plugin.StartupPluginReadiness;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class StartupPluginConfigurationTest {
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            StartupPluginConfiguration.class, CompanyStartupFixture.class);

    @Test
    void
            initializesAnIndependentStartupPluginBeforeItsRuntimeWithoutAProviderSpecificPostProcessor() {
        CompanyStartupFixture.SCHEMA_READY.set(false);
        runner.withBean(Ready.class)
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            assertThat(context)
                                    .hasSingleBean(CompanyStartupFixture.CompanyRuntime.class);
                        });
    }

    @Test
    void refusesRuntimeCreationWhenThePlatformReadinessBoundaryIsMissing() {
        CompanyStartupFixture.SCHEMA_READY.set(false);
        runner.run(context -> assertThat(context).hasFailed());
    }

    static final class Ready implements StartupPluginReadiness, InitializingBean {
        @Override
        public void afterPropertiesSet() {
            CompanyStartupFixture.SCHEMA_READY.set(true);
        }

        @Override
        public void requireInitialized(String pluginId) {
            if (!CompanyStartupFixture.SCHEMA_READY.get())
                throw new IllegalStateException("Not initialized");
        }
    }
}
