package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.plugin.PluginContext;
import io.framework.core.node.NodeTypeDtos;
import io.framework.core.node.NodeTypeService;
import io.framework.core.node.NodeTypeStatus;
import io.framework.core.node.PlatformBootstrap;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;

/**
 * Installs the harmless diagnostic plugin only in the explicitly activated framework-test-fixture
 * profile. This configuration is absent from normal deployments.
 */
@Configuration(proxyBeanMethods = false)
@Profile("framework-test-fixture")
@ConditionalOnProperty(prefix = "framework.test-fixture", name = "enabled", havingValue = "true")
public class FrameworkTestFixtureConfiguration {
    private static final String PLUGIN_ID = "io.framework.test-fixture";
    private static final String NODE_NAMESPACE = "APP.io.framework.test-fixture";
    private static final String NODE_TYPE_CODE = "DIAGNOSTIC";

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean(
            PluginContextFactory.class)
    PluginContextFactory testFixturePluginContextFactory() {
        return (pluginId, manifest) -> {
            if (!PLUGIN_ID.equals(pluginId)
                    || manifest == null
                    || !manifest.requiredServices().isEmpty()) {
                throw new IllegalStateException(
                        "Test fixture context accepts only its service-free diagnostic plugin");
            }
            return new PluginContext() {
                @Override
                public <T> T service(String serviceId, Class<T> serviceContract) {
                    throw new IllegalStateException(
                            "The Framework test fixture declares no service dependencies");
                }

                @Override
                public Map<String, String> configuration() {
                    return Map.of();
                }
            };
        };
    }

    @Bean
    @Order(10)
    ApplicationRunner installFrameworkTestFixture(
            PluginArtifactPipeline pipeline,
            PluginRuntimeCoordinator coordinator,
            PluginInstallationService installations,
            PluginContextFactory contextFactory,
            NodeTypeService nodeTypes,
            ObjectMapper mapper,
            @Value("${framework.test-fixture.plugin-directory}") Path pluginDirectory,
            @Value("${framework.plugin.framework-api-version}") String frameworkApiVersion) {
        return arguments -> {
            try (PluginArtifactPipeline.ScannedPluginSet scanned =
                    pipeline.scan(pluginDirectory, frameworkApiVersion)) {
                List<PluginArtifact> plugins = scanned.plugins();
                if (plugins.size() != 1
                        || !PLUGIN_ID.equals(plugins.get(0).manifest().pluginId())) {
                    throw new IllegalStateException(
                            "Test fixture directory must contain exactly the Framework diagnostic plugin");
                }

                ensureDiagnosticNodeType(nodeTypes, mapper);
                PluginArtifact artifact = plugins.get(0);
                var active =
                        installations.findByStatus(PluginInstallationStatus.ACTIVE.code()).stream()
                                .filter(item -> PLUGIN_ID.equals(item.pluginId()))
                                .findFirst();
                if (active.isPresent()) {
                    var installed = active.get();
                    if (!installed.pluginVersion().equals(artifact.manifest().pluginVersion())
                            || !installed.artifactSha256().equals(artifact.sha256())) {
                        throw new IllegalStateException(
                                "Active test fixture differs from the supplied artifact; explicitly uninstall before replacement");
                    }
                    return;
                }

                PluginContext context = contextFactory.create(PLUGIN_ID, artifact.manifest());
                coordinator.install(scanned, artifact, context);
            }
        };
    }

    private void ensureDiagnosticNodeType(NodeTypeService nodeTypes, ObjectMapper mapper) {
        ObjectNode attributesSchema =
                mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        ObjectNode relationRules = mapper.createObjectNode().put("schemaVersion", 2);
        relationRules.set("outgoing", mapper.createArrayNode());
        ObjectNode emptyRules = mapper.createObjectNode();

        var existing =
                nodeTypes.list(NODE_NAMESPACE, null, 0, 200).items().stream()
                        .filter(item -> NODE_TYPE_CODE.equals(item.code()))
                        .findFirst();
        if (existing.isPresent()) {
            var nodeType = existing.get();
            if (!NodeTypeStatus.ACTIVE.matches(nodeType.status())
                    || !attributesSchema.equals(nodeType.attributesSchema())
                    || !relationRules.equals(nodeType.relationRules())) {
                throw new IllegalStateException(
                        "Existing Framework test diagnostic NodeType is retired or has an incompatible contract");
            }
            return;
        }

        nodeTypes.create(
                new NodeTypeDtos.CreateRequest(
                        NODE_NAMESPACE,
                        NODE_TYPE_CODE,
                        "Framework Test Diagnostic",
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        attributesSchema,
                        relationRules,
                        emptyRules,
                        emptyRules,
                        "Dedicated harmless echo Node for isolated Framework integration tests"));
    }
}
