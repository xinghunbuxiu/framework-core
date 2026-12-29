package io.framework.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.core.authorization.AppAuthorizationService;
import io.framework.core.plugin.PluginInstallationStatus;
import org.junit.jupiter.api.Test;

class ProtocolCodeParsingTest {

    @Test
    void parsesStableCodesWithoutDependingOnEnumValueOf() {
        assertThat(AppAuthorizationService.Decision.require("APPROVED"))
                .isEqualTo(AppAuthorizationService.Decision.APPROVED);
        assertThat(PluginInstallationStatus.require("ACTIVE"))
                .isEqualTo(PluginInstallationStatus.ACTIVE);
    }

    @Test
    void rejectsUnknownAndCaseChangedCodes() {
        assertThatThrownBy(() -> AppAuthorizationService.Decision.require("approved"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown App authorization decision");
        assertThatThrownBy(() -> PluginInstallationStatus.require("active"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown plugin installation status");
    }
}
