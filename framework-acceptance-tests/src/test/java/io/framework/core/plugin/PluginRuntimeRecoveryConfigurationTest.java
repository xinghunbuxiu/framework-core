package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

class PluginRuntimeRecoveryConfigurationTest {

    private final PluginRuntimeRecoveryConfiguration configuration =
            new PluginRuntimeRecoveryConfiguration();

    @Test
    void startupRunnerRecoversDurableActiveInstallations() throws Exception {
        PluginRuntimeCoordinator coordinator = mock(PluginRuntimeCoordinator.class);
        PluginArtifactPipeline pipeline = mock(PluginArtifactPipeline.class);
        PluginContextFactory contextFactory = mock(PluginContextFactory.class);
        when(coordinator.recoverActiveInstallations(eq(pipeline), eq("1.2.0"), eq(contextFactory)))
                .thenReturn(new PluginRuntimeCoordinator.RecoveryReport(List.of(), List.of()));

        ApplicationRunner runner =
                configuration.pluginRuntimeRecoveryRunner(
                        coordinator, pipeline, contextFactory, "1.2.0");
        runner.run(mock(ApplicationArguments.class));

        verify(coordinator).recoverActiveInstallations(pipeline, "1.2.0", contextFactory);
    }

    @Test
    void startupFailsClosedWhenAnyActivePluginCannotBeRecovered() {
        PluginRuntimeCoordinator coordinator = mock(PluginRuntimeCoordinator.class);
        PluginArtifactPipeline pipeline = mock(PluginArtifactPipeline.class);
        PluginContextFactory contextFactory = mock(PluginContextFactory.class);
        when(coordinator.recoverActiveInstallations(eq(pipeline), eq("1.2.0"), eq(contextFactory)))
                .thenReturn(
                        new PluginRuntimeCoordinator.RecoveryReport(
                                List.of(),
                                List.of(
                                        new PluginRuntimeCoordinator.RecoveryFailure(
                                                "org.example.unavailable",
                                                "DEPENDENCY_NOT_RECOVERED"))));

        ApplicationRunner runner =
                configuration.pluginRuntimeRecoveryRunner(
                        coordinator, pipeline, contextFactory, "1.2.0");

        assertThatThrownBy(() -> runner.run(mock(ApplicationArguments.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("org.example.unavailable:DEPENDENCY_NOT_RECOVERED");
    }
}
