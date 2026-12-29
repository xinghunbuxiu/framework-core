package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.framework.api.plugin.StartupPluginDefinition;
import io.framework.core.gate.GateRegistry;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class StartupPluginOwnershipTest {
    @Test
    void ordinaryLifecycleCannotDisableOrUninstallAnIndependentlyNamedStartupPlugin() {
        PluginInstallationService installations = mock(PluginInstallationService.class);
        var runtime =
                new PluginRuntimeCoordinator(
                        installations,
                        mock(PluginNodeProvisioningService.class),
                        mock(PluginNodeLifecycleService.class),
                        mock(GateRegistry.class),
                        mock(PluginServiceAccessService.class),
                        mock(PluginServiceLifecycle.class),
                        mock(PluginApplicationFactory.class),
                        Duration.ZERO,
                        List.of(
                                new StartupPluginDefinition(
                                        "company.identity", StartupPluginOwnershipTest.class)));
        assertThatThrownBy(() -> runtime.disable("company.identity", 1))
                .isInstanceOf(PluginInstallationService.PluginInstallationConflictException.class)
                .hasMessageContaining("reserved");
        assertThatThrownBy(() -> runtime.uninstall("company.identity", 1))
                .isInstanceOf(PluginInstallationService.PluginInstallationConflictException.class)
                .hasMessageContaining("reserved");
        verifyNoInteractions(installations);
    }
}
