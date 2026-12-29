package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/**
 * Enables durable plugin recovery only when the deployment explicitly supplies its artifact
 * locations, API compatibility version and restricted plugin context.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "framework.plugin", name = "enabled", havingValue = "true")
public class PluginRuntimeRecoveryConfiguration {

    @Bean
    PluginArtifactPipeline pluginArtifactPipeline(
            ObjectMapper mapper,
            @Value("${framework.plugin.staging-root}") java.nio.file.Path stagingRoot,
            @Value("${framework.plugin.artifact-store-root}")
                    java.nio.file.Path artifactStoreRoot) {
        return new PluginArtifactPipeline(stagingRoot, artifactStoreRoot, mapper);
    }

    @Bean
    @ConditionalOnProperty(prefix = "framework.plugin", name = "release-root")
    FirstPartyPluginReleaseSource firstPartyPluginReleaseSource(
            PluginArtifactPipeline pipeline,
            ObjectProvider<PluginPublisherKeyService> publisherKeys,
            @Value("${framework.plugin.release-root}") java.nio.file.Path releaseRoot,
            @Value("${framework.plugin.framework-api-version}") String frameworkApiVersion,
            @Value("${framework.plugin.release.trusted-ed25519-public-keys:}")
                    String trustedKeysCsv,
            @Value("${framework.plugin.release.require-publisher-signature:false}")
                    boolean requirePublisherSignature) {
        List<PublicKey> configKeys =
                PluginReleaseManifestSignature.parsePublicKeys(
                        Arrays.stream(trustedKeysCsv.split(","))
                                .map(String::trim)
                                .filter(s -> !s.isEmpty())
                                .toList());
        PublisherTrustKeySource trust = () -> mergeTrustKeys(configKeys, publisherKeys);
        return new FirstPartyPluginReleaseSource(
                releaseRoot, pipeline, frameworkApiVersion, trust, requirePublisherSignature);
    }

    static List<PublicKey> mergeTrustKeys(
            List<PublicKey> configKeys, ObjectProvider<PluginPublisherKeyService> publisherKeys) {
        List<PublicKey> merged = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (configKeys != null) {
            for (PublicKey key : configKeys) {
                String encoded = PluginReleaseManifestSignature.publicKeyBase64(key);
                if (seen.add(encoded)) merged.add(key);
            }
        }
        PluginPublisherKeyService service =
                publisherKeys == null ? null : publisherKeys.getIfAvailable();
        if (service != null) {
            for (PublicKey key : service.listActivePublicKeys()) {
                String encoded = PluginReleaseManifestSignature.publicKeyBase64(key);
                if (seen.add(encoded)) merged.add(key);
            }
        }
        return List.copyOf(merged);
    }

    @Bean
    @Order(0)
    ApplicationRunner pluginRuntimeRecoveryRunner(
            PluginRuntimeCoordinator coordinator,
            PluginArtifactPipeline pipeline,
            PluginContextFactory contextFactory,
            @Value("${framework.plugin.framework-api-version}") String frameworkApiVersion) {
        return arguments -> {
            PluginRuntimeCoordinator.RecoveryReport report =
                    coordinator.recoverActiveInstallations(
                            pipeline, frameworkApiVersion, contextFactory);
            if (!report.failures().isEmpty()) {
                String failures =
                        report.failures().stream()
                                .map(failure -> failure.pluginId() + ":" + failure.failureType())
                                .collect(java.util.stream.Collectors.joining(", "));
                throw new IllegalStateException("Plugin runtime recovery failed: " + failures);
            }
        };
    }
}
