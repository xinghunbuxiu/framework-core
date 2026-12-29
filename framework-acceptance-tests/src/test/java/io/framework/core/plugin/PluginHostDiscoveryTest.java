package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.framework.api.plugin.PluginManifest;
import io.framework.api.plugin.PluginServiceExport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

class PluginHostDiscoveryTest {
    private static final String OWNER = "company.orders";
    private static final String SERVICE = "company.orders.store";
    private static final String VERSION = "1.0.0";
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(KernelExtensions.class);

    /** A company-owned shared contract outside the kernel API package. */
    public interface CompanyOrderAccess {
        String result();
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import({PluginServiceRegistry.class, PluginServiceCatalog.class, PluginServiceLifecycle.class})
    static class KernelExtensions {}

    @TestConfiguration(proxyBeanMethods = false)
    static class CompanyHost {
        @Bean
        PluginServiceExport<CompanyOrderAccess> orderService() {
            return new PluginServiceExport<>(
                    OWNER,
                    SERVICE,
                    VERSION,
                    CompanyOrderAccess.class,
                    () -> "company order result");
        }
    }

    @Test
    void kernelExtensionContextStartsWithoutAnyBusinessHost() {
        runner.run(
                context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(PluginServiceCatalog.class).ownedBy(OWNER))
                            .isEmpty();
                });
    }

    @Test
    void companyContractAndHostAreDiscoveredWithoutKernelOrApiPackageEdits() {
        runner.withUserConfiguration(CompanyHost.class)
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            PluginServiceRegistry registry =
                                    context.getBean(PluginServiceRegistry.class);
                            PluginServiceLifecycle lifecycle =
                                    context.getBean(PluginServiceLifecycle.class);
                            lifecycle.registerForOwner(OWNER);
                            assertThat(registry.resolve(SERVICE, VERSION, CompanyOrderAccess.class))
                                    .get()
                                    .extracting(CompanyOrderAccess::result)
                                    .isEqualTo("company order result");
                            lifecycle.unregisterForOwner(OWNER);
                            assertThat(registry.resolve(SERVICE, VERSION, CompanyOrderAccess.class))
                                    .isEmpty();
                        });
    }

    @Test
    void foreignDurableGrantCannotBypassCurrentHostOwnership() {
        runner.withUserConfiguration(CompanyHost.class)
                .run(
                        context -> {
                            PluginServiceGrantService grants =
                                    mock(PluginServiceGrantService.class);
                            when(grants.isGranted("company.other", SERVICE, VERSION))
                                    .thenReturn(true);
                            PluginServiceAccessService access =
                                    new PluginServiceAccessService(
                                            grants,
                                            context.getBean(PluginServiceRegistry.class),
                                            context.getBean(PluginServiceCatalog.class));
                            PluginManifest manifest =
                                    new PluginManifest(
                                            2,
                                            "company.other",
                                            VERSION,
                                            new PluginManifest.ApiVersionRange(
                                                    "0.1.0-SNAPSHOT", "1.0.0"),
                                            List.of(),
                                            List.of(
                                                    new PluginManifest.ServiceRequirement(
                                                            SERVICE, VERSION)),
                                            List.of());

                            assertThatThrownBy(
                                            () ->
                                                    access.resolve(
                                                            "company.other",
                                                            manifest,
                                                            SERVICE,
                                                            CompanyOrderAccess.class))
                                    .isInstanceOf(IllegalArgumentException.class)
                                    .hasMessageContaining("owning plugin");
                        });
    }
}
