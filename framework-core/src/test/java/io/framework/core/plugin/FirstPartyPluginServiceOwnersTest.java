package io.framework.core.plugin;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FirstPartyPluginServiceOwnersTest {

    @Test
    void allowsExclusiveServiceToOwnerOnly() {
        assertThatCode(() -> FirstPartyPluginServiceOwners.requireGrantAllowed(
            "io.framework.payment", "framework.payment.account"))
            .doesNotThrowAnyException();
        assertThatThrownBy(() -> FirstPartyPluginServiceOwners.requireGrantAllowed(
            "io.framework.organization", "framework.payment.account"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("owning plugin");
    }

    @Test
    void allowsSharedKernelServicesToAnyPlugin() {
        assertThatCode(() -> FirstPartyPluginServiceOwners.requireGrantAllowed(
            "io.framework.payment", "framework.secret.material"))
            .doesNotThrowAnyException();
        assertThatCode(() -> FirstPartyPluginServiceOwners.requireGrantAllowed(
            "io.framework.integration", "framework.secret.material"))
            .doesNotThrowAnyException();
        assertThatCode(() -> FirstPartyPluginServiceOwners.requireGrantAllowed(
            "io.framework.storage", "framework.integration.connector-catalog"))
            .doesNotThrowAnyException();
        assertThatCode(() -> FirstPartyPluginServiceOwners.requireGrantAllowed(
            "org.example.third.party", "framework.integration.connector-catalog"))
            .doesNotThrowAnyException();
        assertThatCode(() -> FirstPartyPluginServiceOwners.requireGrantAllowed(
            "io.framework.storage", "framework.integration.connection-lookup"))
            .doesNotThrowAnyException();
        assertThat(FirstPartyPluginServiceOwners.isSharedKernelService("framework.secret.material"))
            .isTrue();
        assertThat(FirstPartyPluginServiceOwners.isSharedKernelService(
            "framework.integration.connector-catalog")).isTrue();
        assertThat(FirstPartyPluginServiceOwners.isSharedKernelService(
            "framework.integration.connection-lookup")).isTrue();
    }

    @Test
    void resolvesExclusiveServiceOwnedByPlugin() {
        assertThat(FirstPartyPluginServiceOwners.exclusiveServiceOwnedBy("io.framework.payment"))
            .contains("framework.payment.account");
        assertThat(FirstPartyPluginServiceOwners.exclusiveServiceOwnedBy("io.framework.messaging"))
            .contains("framework.messaging.channel");
        assertThat(FirstPartyPluginServiceOwners.exclusiveServiceOwnedBy("io.framework.workflow"))
            .contains("framework.workflow.definition");
        assertThat(FirstPartyPluginServiceOwners.exclusiveServiceOwnedBy("io.framework.search"))
            .contains("framework.search.index");
        assertThat(FirstPartyPluginServiceOwners.exclusiveServiceOwnedBy("io.framework.reporting"))
            .contains("framework.reporting.report");
        assertThat(FirstPartyPluginServiceOwners.exclusiveServiceOwnedBy("io.framework.ai"))
            .contains("framework.ai.model");
        assertThat(FirstPartyPluginServiceOwners.exclusiveServiceOwnedBy("org.example.other"))
            .isEmpty();
    }
}
