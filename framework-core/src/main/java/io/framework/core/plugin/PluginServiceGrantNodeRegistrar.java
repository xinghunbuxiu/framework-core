package io.framework.core.plugin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.core.auth.authorization.PlatformAdministratorGuard;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.node.NodeCodes;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Exposes platform-owned plugin service-grant and runtime-lifecycle administration through Gate.
 * Every handler repeats the Platform Administrator check after Gate authorization.
 */
@Component
public final class PluginServiceGrantNodeRegistrar {

    private final GateRegistry gate;
    private final PluginServiceGrantService grants;
    private final PluginInstallationService installations;
    private final PluginRuntimeCoordinator coordinator;
    private final ObjectProvider<PluginArtifactPipeline> pipelines;
    private final ObjectProvider<PluginContextFactory> contextFactories;
    private final ObjectProvider<FirstPartyPluginReleaseSource> releaseSources;
    private final String frameworkApiVersion;
    private final PlatformAdministratorGuard administrators;
    private final ObjectMapper mapper;

    public PluginServiceGrantNodeRegistrar(GateRegistry gate, PluginServiceGrantService grants,
                                           PluginInstallationService installations,
                                           PluginRuntimeCoordinator coordinator,
                                           ObjectProvider<PluginArtifactPipeline> pipelines,
                                           ObjectProvider<PluginContextFactory> contextFactories,
                                           ObjectProvider<FirstPartyPluginReleaseSource> releaseSources,
                                           @Value("${framework.plugin.framework-api-version:}")
                                           String frameworkApiVersion,
                                           PlatformAdministratorGuard administrators,
                                           ObjectMapper mapper) {
        this.gate = gate;
        this.grants = grants;
        this.installations = installations;
        this.coordinator = coordinator;
        this.pipelines = pipelines;
        this.contextFactories = contextFactories;
        this.releaseSources = releaseSources;
        this.frameworkApiVersion = frameworkApiVersion == null ? "" : frameworkApiVersion;
        this.administrators = administrators;
        this.mapper = mapper;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        List<NodeManifest.Entry> entries = List.of(
            entry(NodeCodes.PLUGIN_SERVICE_GRANT_CREATE, """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId","contractVersion"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200},
                   "contractVersion":{"type":"string","minLength":1,"maxLength":64}}}
                """),
            entry(NodeCodes.PLUGIN_SERVICE_GRANT_REVOKE, """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId","expectedRevision"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200},
                   "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(NodeCodes.PLUGIN_SERVICE_GRANT_REGRANT, """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId","contractVersion","expectedRevision"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200},
                   "contractVersion":{"type":"string","minLength":1,"maxLength":64},
                   "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(NodeCodes.PLUGIN_SERVICE_GRANT_GET, """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200}}}
                """),
            entry(NodeCodes.PLUGIN_INSTALLATION_LIST, """
                {"type":"object","additionalProperties":false,
                 "required":["limit"],
                 "properties":{"limit":{"type":"integer","minimum":1,"maximum":100},
                   "afterPluginId":{"type":"string","minLength":3,"maxLength":200,
                     "pattern":"^[a-z][a-z0-9]*([.][a-z][a-z0-9-]*)+$"}}}
                """, installationPageSchema()),
            entry(NodeCodes.PLUGIN_INSTALLATION_GET, """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId"],
                 "properties":{"pluginId":{"type":"string","minLength":3,"maxLength":200,
                   "pattern":"^[a-z][a-z0-9]*([.][a-z][a-z0-9-]*)+$"}}}
                """, installationSchema()),
            entry(NodeCodes.PLUGIN_RUNTIME_DISABLE, revisionInputSchema(), lifecycleResultSchema()),
            entry(NodeCodes.PLUGIN_RUNTIME_CLEANUP_RETRY, revisionInputSchema(), lifecycleResultSchema()),
            entry(NodeCodes.PLUGIN_INSTALLATION_UNINSTALL, revisionInputSchema(), lifecycleResultSchema()),
            entry(NodeCodes.PLUGIN_RUNTIME_ENABLE, revisionInputSchema(), lifecycleResultSchema()),
            entry(NodeCodes.PLUGIN_INSTALLATION_INSTALL, """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","pluginVersion"],
                 "properties":{"pluginId":{"type":"string","minLength":3,"maxLength":200,
                   "pattern":"^[a-z][a-z0-9]*([.][a-z][a-z0-9-]*)+$"},
                   "pluginVersion":{"type":"string","minLength":1,"maxLength":64}}}
                """, lifecycleResultSchema()),
            entry(NodeCodes.PLUGIN_INSTALLATION_RELEASES_LIST, """
                {"type":"object","additionalProperties":false,"properties":{}}
                """, releasePageSchema())
        );

        Map<String, NodeHandler> handlers = new HashMap<>();
        handlers.put(NodeCodes.PLUGIN_SERVICE_GRANT_CREATE, admin((input, context) -> mapper.valueToTree(grants.grant(
            requiredText(input, "pluginId"), requiredText(input, "serviceId"),
            requiredText(input, "contractVersion"), context))));
        handlers.put(NodeCodes.PLUGIN_SERVICE_GRANT_REVOKE, admin((input, context) -> mapper.valueToTree(grants.revoke(
            requiredText(input, "pluginId"), requiredText(input, "serviceId"),
            requiredLong(input, "expectedRevision"), context))));
        handlers.put(NodeCodes.PLUGIN_SERVICE_GRANT_REGRANT, admin((input, context) -> mapper.valueToTree(grants.regrant(
            requiredText(input, "pluginId"), requiredText(input, "serviceId"),
            requiredText(input, "contractVersion"), requiredLong(input, "expectedRevision"), context))));
        handlers.put(NodeCodes.PLUGIN_SERVICE_GRANT_GET, admin((input, context) -> mapper.valueToTree(grants.findRequired(
            requiredText(input, "pluginId"), requiredText(input, "serviceId"), context))));
        handlers.put(NodeCodes.PLUGIN_INSTALLATION_LIST, admin((input, context) -> {
            int limit = requiredInt(input, "limit");
            String after = optionalText(input, "afterPluginId");
            List<PluginInstallationService.Installation> page = installations.findPage(after, limit);
            boolean hasMore = page.size() > limit;
            List<InstallationView> items = page.stream().limit(limit)
                .map(this::installationView).toList();
            String next = hasMore ? items.get(items.size() - 1).pluginId() : null;
            return mapper.valueToTree(new InstallationPage(items, next));
        }));
        handlers.put(NodeCodes.PLUGIN_INSTALLATION_GET, admin((input, context) -> mapper.valueToTree(
            installationView(installations.findRequired(requiredText(input, "pluginId"))))));
        handlers.put(NodeCodes.PLUGIN_RUNTIME_DISABLE, admin((input, context) -> mapper.valueToTree(
            coordinator.disable(requiredText(input, "pluginId"), requiredLong(input, "expectedRevision")))));
        handlers.put(NodeCodes.PLUGIN_RUNTIME_CLEANUP_RETRY, admin((input, context) -> mapper.valueToTree(
            coordinator.retryPendingCleanup(requiredText(input, "pluginId"),
                requiredLong(input, "expectedRevision")))));
        handlers.put(NodeCodes.PLUGIN_INSTALLATION_UNINSTALL, admin((input, context) -> mapper.valueToTree(
            coordinator.uninstall(requiredText(input, "pluginId"),
                requiredLong(input, "expectedRevision")))));
        handlers.put(NodeCodes.PLUGIN_RUNTIME_ENABLE, admin((input, context) -> mapper.valueToTree(
            coordinator.enable(requiredText(input, "pluginId"),
                requiredLong(input, "expectedRevision"),
                requirePipeline(), requireFrameworkApiVersion(), requireContextFactory()))));
        handlers.put(NodeCodes.PLUGIN_INSTALLATION_INSTALL, admin((input, context) -> mapper.valueToTree(
            coordinator.installFromRelease(requiredText(input, "pluginId"),
                requiredText(input, "pluginVersion"),
                requireReleaseSource(), requireContextFactory()))));
        handlers.put(NodeCodes.PLUGIN_INSTALLATION_RELEASES_LIST, admin((input, context) -> mapper.valueToTree(
            new ReleasePage(requireReleaseSource().listReleases()))));

        gate.register(new NodeManifest("1", PlatformBootstrap.PLUGIN_NODE_ID, NodeCodes.PLUGIN_NODE_TYPE_PATH, entries), handlers);
    }

    public static List<String> administrativeActionIds() {
        return NodeCodes.pluginAdministrationActionIds();
    }

    private PluginArtifactPipeline requirePipeline() {
        PluginArtifactPipeline pipeline = pipelines.getIfAvailable();
        if (pipeline == null)
            throw new IllegalStateException(
                "Plugin runtime artifact pipeline is not configured; set framework.plugin.enabled=true");
        return pipeline;
    }

    private FirstPartyPluginReleaseSource requireReleaseSource() {
        FirstPartyPluginReleaseSource releases = releaseSources.getIfAvailable();
        if (releases == null)
            throw new IllegalStateException(
                "First-party plugin release root is not configured; set framework.plugin.release-root");
        return releases;
    }

    private PluginContextFactory requireContextFactory() {
        PluginContextFactory factory = contextFactories.getIfAvailable();
        if (factory == null)
            throw new IllegalStateException(
                "Plugin context factory is not configured; set framework.plugin.enabled=true");
        return factory;
    }

    private String requireFrameworkApiVersion() {
        if (frameworkApiVersion.isBlank())
            throw new IllegalStateException(
                "framework.plugin.framework-api-version is required to enable plugins");
        return frameworkApiVersion;
    }

    private NodeHandler admin(NodeHandler operation) {
        return (input, context) -> {
            administrators.requireHumanAdministrator(context);
            return operation.handle(input, context);
        };
    }

    private NodeManifest.Entry entry(String action, String inputSchema) {
        return entry(action, inputSchema, grantSchema());
    }

    private NodeManifest.Entry entry(String action, String inputSchema, JsonNode outputSchema) {
        return new NodeManifest.Entry(action, NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
            NodeManifest.Requirement.REQUIRED, schema(inputSchema), outputSchema);
    }

    private String revisionInputSchema() {
        return """
            {"type":"object","additionalProperties":false,
             "required":["pluginId","expectedRevision"],
             "properties":{"pluginId":{"type":"string","minLength":3,"maxLength":200,
               "pattern":"^[a-z][a-z0-9]*([.][a-z][a-z0-9-]*)+$"},
               "expectedRevision":{"type":"integer","minimum":1}}}
            """;
    }

    private JsonNode lifecycleResultSchema() {
        JsonNode result = schema("""
            {"type":"object","additionalProperties":false,
             "required":["pluginId","status","revision","outcome","completed"],
             "properties":{
               "pluginId":{"type":"string"},
               "status":{"type":"string"},
               "revision":{"type":"integer","minimum":1},
               "outcome":{"type":"string"},
               "completed":{"type":"boolean"}}}
            """);
        com.fasterxml.jackson.databind.node.ArrayNode statuses = mapper.createArrayNode();
        PluginInstallationStatus.codes().forEach(statuses::add);
        ((com.fasterxml.jackson.databind.node.ObjectNode) result.path("properties").path("status"))
            .set("enum", statuses);
        com.fasterxml.jackson.databind.node.ArrayNode outcomes = mapper.createArrayNode();
        PluginLifecycleOutcome.codes().forEach(outcomes::add);
        ((com.fasterxml.jackson.databind.node.ObjectNode) result.path("properties").path("outcome"))
            .set("enum", outcomes);
        return result;
    }

    private JsonNode installationSchema() {
        JsonNode installation = schema("""
            {"type":"object","additionalProperties":false,
             "required":["pluginId","pluginVersion","artifactSha256","status","failureCode",
                         "revision","installedAt","updatedAt"],
             "properties":{
               "pluginId":{"type":"string"},"pluginVersion":{"type":"string"},
               "artifactSha256":{"type":"string","pattern":"^[0-9a-f]{64}$"},
               "status":{"type":"string"},
               "failureCode":{"type":["string","null"]},
               "revision":{"type":"integer","minimum":1},
               "installedAt":{"type":["string","null"],"format":"date-time"},
               "updatedAt":{"type":"string","format":"date-time"}}}
            """);
        com.fasterxml.jackson.databind.node.ArrayNode statusCodes = mapper.createArrayNode();
        PluginInstallationStatus.codes().forEach(statusCodes::add);
        ((com.fasterxml.jackson.databind.node.ObjectNode) installation.path("properties").path("status"))
            .set("enum", statusCodes);
        return installation;
    }
    private JsonNode installationPageSchema() {
        JsonNode page = schema("""
            {"type":"object","additionalProperties":false,
             "required":["items","nextAfterPluginId"],
             "properties":{
               "items":{"type":"array"},
               "nextAfterPluginId":{"type":["string","null"]}}}
            """);
        ((com.fasterxml.jackson.databind.node.ObjectNode) page.path("properties").path("items"))
            .set("items", installationSchema());
        return page;
    }

    private JsonNode releasePageSchema() {
        JsonNode page = schema("""
            {"type":"object","additionalProperties":false,
             "required":["items"],
             "properties":{"items":{"type":"array"}}}
            """);
        JsonNode item = schema("""
            {"type":"object","additionalProperties":false,
             "required":["pluginId","pluginVersion","artifactSha256"],
             "properties":{
               "pluginId":{"type":"string"},
               "pluginVersion":{"type":"string"},
               "artifactSha256":{"type":"string","pattern":"^[0-9a-f]{64}$"}}}
            """);
        ((com.fasterxml.jackson.databind.node.ObjectNode) page.path("properties").path("items"))
            .set("items", item);
        return page;
    }

    private InstallationView installationView(PluginInstallationService.Installation installation) {
        return new InstallationView(installation.pluginId(), installation.pluginVersion(),
            installation.artifactSha256(), installation.status(), installation.failureCode(),
            installation.revision(), installation.installedAt(), installation.updatedAt());
    }

    private record InstallationView(String pluginId, String pluginVersion, String artifactSha256,
                                    String status, String failureCode, long revision,
                                    java.time.OffsetDateTime installedAt,
                                    java.time.OffsetDateTime updatedAt) {}
    private record InstallationPage(List<InstallationView> items, String nextAfterPluginId) {}
    private record ReleasePage(List<FirstPartyPluginReleaseSource.ReleaseDescriptor> items) {}

    private JsonNode schema(String value) {
        try {
            return mapper.readTree(value);
        } catch (Exception exception) {
            throw new IllegalStateException("Invalid Plugin administration Manifest schema", exception);
        }
    }

    private JsonNode grantSchema() {
        return schema("""
            {"type":"object","additionalProperties":false,
             "required":["pluginId","serviceId","contractVersion","status","revision",
                         "grantedAt","revokedAt","updatedAt"],
             "properties":{
               "pluginId":{"type":"string"},"serviceId":{"type":"string"},
               "contractVersion":{"type":"string"},"status":{"type":"string","enum":["GRANTED","REVOKED"]},
               "revision":{"type":"integer"},
               "grantedAt":{"type":["string","null"],"format":"date-time"},
               "revokedAt":{"type":["string","null"],"format":"date-time"},
               "updatedAt":{"type":["string","null"],"format":"date-time"}}}
            """);
    }

    private String requiredText(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank())
            throw new IllegalArgumentException(field + " is required");
        return value.asText();
    }

    private String optionalText(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual() || value.asText().isBlank())
            throw new IllegalArgumentException(field + " must be a non-blank string");
        return value.asText();
    }

    private int requiredInt(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt())
            throw new IllegalArgumentException(field + " must be an integer");
        return value.intValue();
    }

    private long requiredLong(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1)
            throw new IllegalArgumentException(field + " must be a positive integer");
        return value.longValue();
    }
}
