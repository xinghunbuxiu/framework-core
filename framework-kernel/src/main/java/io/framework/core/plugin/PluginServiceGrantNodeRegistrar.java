package io.framework.core.plugin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.NodeCodes;
import io.framework.core.node.PlatformBootstrap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 通过 Gate 暴露平台持有的插件服务授权与运行时生命周期管理。 每个 Handler 在 Gate 授权之后再次校验平台管理员身份。 入参/出参均经 record 的 treeToValue
 * / valueToTree 映射，禁止离散字段字面量拼装。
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
    private final PluginPublisherKeyService publisherKeys;
    private final PluginPackagedDocsService packagedDocs;
    private final String frameworkApiVersion;
    private final PlatformAdministratorGuard administrators;
    private final ObjectMapper mapper;

    public PluginServiceGrantNodeRegistrar(
            GateRegistry gate,
            PluginServiceGrantService grants,
            PluginInstallationService installations,
            PluginRuntimeCoordinator coordinator,
            ObjectProvider<PluginArtifactPipeline> pipelines,
            ObjectProvider<PluginContextFactory> contextFactories,
            ObjectProvider<FirstPartyPluginReleaseSource> releaseSources,
            PluginPublisherKeyService publisherKeys,
            PluginPackagedDocsService packagedDocs,
            @Value("${framework.plugin.framework-api-version:}") String frameworkApiVersion,
            PlatformAdministratorGuard administrators,
            ObjectMapper mapper) {
        this.gate = gate;
        this.grants = grants;
        this.installations = installations;
        this.coordinator = coordinator;
        this.pipelines = pipelines;
        this.contextFactories = contextFactories;
        this.releaseSources = releaseSources;
        this.publisherKeys = publisherKeys;
        this.packagedDocs = packagedDocs;
        this.frameworkApiVersion = frameworkApiVersion == null ? "" : frameworkApiVersion;
        this.administrators = administrators;
        this.mapper = mapper;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        List<NodeManifest.Entry> entries =
                List.of(
                        entry(
                                NodeCodes.PLUGIN_SERVICE_GRANT_CREATE,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId","contractVersion"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200},
                   "contractVersion":{"type":"string","minLength":1,"maxLength":64}}}
                """),
                        entry(
                                NodeCodes.PLUGIN_SERVICE_GRANT_REVOKE,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId","expectedRevision"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200},
                   "expectedRevision":{"type":"integer","minimum":1}}}
                """),
                        entry(
                                NodeCodes.PLUGIN_SERVICE_GRANT_REGRANT,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId","contractVersion","expectedRevision"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200},
                   "contractVersion":{"type":"string","minLength":1,"maxLength":64},
                   "expectedRevision":{"type":"integer","minimum":1}}}
                """),
                        entry(
                                NodeCodes.PLUGIN_SERVICE_GRANT_GET,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200}}}
                """),
                        entry(
                                NodeCodes.PLUGIN_INSTALLATION_LIST,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["limit"],
                 "properties":{"limit":{"type":"integer","minimum":1,"maximum":100},
                   "afterPluginId":{"type":"string","minLength":3,"maxLength":200,
                     "pattern":"^[a-z][a-z0-9]*([.][a-z][a-z0-9-]*)+$"}}}
                """,
                                installationPageSchema()),
                        entry(
                                NodeCodes.PLUGIN_INSTALLATION_GET,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId"],
                 "properties":{"pluginId":{"type":"string","minLength":3,"maxLength":200,
                   "pattern":"^[a-z][a-z0-9]*([.][a-z][a-z0-9-]*)+$"}}}
                """,
                                installationSchema()),
                        entry(
                                NodeCodes.PLUGIN_RUNTIME_DISABLE,
                                revisionInputSchema(),
                                lifecycleResultSchema()),
                        entry(
                                NodeCodes.PLUGIN_RUNTIME_CLEANUP_RETRY,
                                revisionInputSchema(),
                                lifecycleResultSchema()),
                        entry(
                                NodeCodes.PLUGIN_INSTALLATION_UNINSTALL,
                                revisionInputSchema(),
                                lifecycleResultSchema()),
                        entry(
                                NodeCodes.PLUGIN_RUNTIME_ENABLE,
                                revisionInputSchema(),
                                lifecycleResultSchema()),
                        entry(
                                NodeCodes.PLUGIN_INSTALLATION_INSTALL,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","pluginVersion"],
                 "properties":{"pluginId":{"type":"string","minLength":3,"maxLength":200,
                   "pattern":"^[a-z][a-z0-9]*([.][a-z][a-z0-9-]*)+$"},
                   "pluginVersion":{"type":"string","minLength":1,"maxLength":64}}}
                """,
                                lifecycleResultSchema()),
                        entry(
                                NodeCodes.PLUGIN_INSTALLATION_RELEASES_LIST,
                                """
                {"type":"object","additionalProperties":false,"properties":{}}
                """,
                                releasePageSchema()),
                        entry(
                                NodeCodes.PLUGIN_PUBLISHER_KEY_REGISTER,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["keyId","displayName","publicKeyEd25519"],
                 "properties":{"keyId":{"type":"string","minLength":1,"maxLength":64,
                   "pattern":"^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$"},
                   "displayName":{"type":"string","minLength":1,"maxLength":200},
                   "publicKeyEd25519":{"type":"string","minLength":1,"maxLength":512}}}
                """,
                                publisherKeySchema()),
                        entry(
                                NodeCodes.PLUGIN_PUBLISHER_KEY_LIST,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["limit"],
                 "properties":{"limit":{"type":"integer","minimum":1,"maximum":200}}}
                """,
                                publisherKeyPageSchema()),
                        entry(
                                NodeCodes.PLUGIN_PUBLISHER_KEY_REVOKE,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["keyId","expectedRevision"],
                 "properties":{"keyId":{"type":"string","minLength":1,"maxLength":64},
                   "expectedRevision":{"type":"integer","minimum":1}}}
                """,
                                publisherKeySchema()),
                        entryService(
                                NodeCodes.PLUGIN_DOCS_LIST,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId"],
                 "properties":{"pluginId":{"type":"string","minLength":3,"maxLength":200,
                   "pattern":"^[a-z][a-z0-9]*([.][a-z][a-z0-9-]*)+$"}}}
                """,
                                docsIndexSchema()),
                        entryService(
                                NodeCodes.PLUGIN_DOCS_GET,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","docName"],
                 "properties":{"pluginId":{"type":"string","minLength":3,"maxLength":200,
                   "pattern":"^[a-z][a-z0-9]*([.][a-z][a-z0-9-]*)+$"},
                   "docName":{"type":"string","enum":["README.md","AI_CONTRACT.md"]}}}
                """,
                                docsContentSchema()));

        Map<String, NodeHandler> handlers = new HashMap<>();
        handlers.put(
                NodeCodes.PLUGIN_SERVICE_GRANT_CREATE,
                admin(
                        (input, context) -> {
                            GrantCreateRequest request = read(input, GrantCreateRequest.class);
                            return mapper.valueToTree(
                                    grants.grant(
                                            request.pluginId(),
                                            request.serviceId(),
                                            request.contractVersion(),
                                            context));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_SERVICE_GRANT_REVOKE,
                admin(
                        (input, context) -> {
                            GrantRevisionRequest request = read(input, GrantRevisionRequest.class);
                            return mapper.valueToTree(
                                    grants.revoke(
                                            request.pluginId(),
                                            request.serviceId(),
                                            request.expectedRevision(),
                                            context));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_SERVICE_GRANT_REGRANT,
                admin(
                        (input, context) -> {
                            GrantRegrantRequest request = read(input, GrantRegrantRequest.class);
                            return mapper.valueToTree(
                                    grants.regrant(
                                            request.pluginId(),
                                            request.serviceId(),
                                            request.contractVersion(),
                                            request.expectedRevision(),
                                            context));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_SERVICE_GRANT_GET,
                admin(
                        (input, context) -> {
                            GrantGetRequest request = read(input, GrantGetRequest.class);
                            return mapper.valueToTree(
                                    grants.findRequired(
                                            request.pluginId(), request.serviceId(), context));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_INSTALLATION_LIST,
                admin(
                        (input, context) -> {
                            InstallationListRequest request =
                                    read(input, InstallationListRequest.class);
                            List<PluginInstallationService.Installation> page =
                                    installations.findPage(
                                            request.afterPluginId(), request.limit());
                            boolean hasMore = page.size() > request.limit();
                            List<InstallationView> items =
                                    page.stream()
                                            .limit(request.limit())
                                            .map(this::installationView)
                                            .toList();
                            String next = hasMore ? items.get(items.size() - 1).pluginId() : null;
                            return mapper.valueToTree(new InstallationPage(items, next));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_INSTALLATION_GET,
                admin(
                        (input, context) -> {
                            PluginIdRequest request = read(input, PluginIdRequest.class);
                            return mapper.valueToTree(
                                    installationView(
                                            installations.findRequired(request.pluginId())));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_RUNTIME_DISABLE,
                admin(
                        (input, context) -> {
                            PluginRevisionRequest request =
                                    read(input, PluginRevisionRequest.class);
                            return mapper.valueToTree(
                                    coordinator.disable(
                                            request.pluginId(), request.expectedRevision()));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_RUNTIME_CLEANUP_RETRY,
                admin(
                        (input, context) -> {
                            PluginRevisionRequest request =
                                    read(input, PluginRevisionRequest.class);
                            return mapper.valueToTree(
                                    coordinator.retryPendingCleanup(
                                            request.pluginId(), request.expectedRevision()));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_INSTALLATION_UNINSTALL,
                admin(
                        (input, context) -> {
                            PluginRevisionRequest request =
                                    read(input, PluginRevisionRequest.class);
                            return mapper.valueToTree(
                                    coordinator.uninstall(
                                            request.pluginId(), request.expectedRevision()));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_RUNTIME_ENABLE,
                admin(
                        (input, context) -> {
                            PluginRevisionRequest request =
                                    read(input, PluginRevisionRequest.class);
                            return mapper.valueToTree(
                                    coordinator.enable(
                                            request.pluginId(),
                                            request.expectedRevision(),
                                            requirePipeline(),
                                            requireFrameworkApiVersion(),
                                            requireContextFactory()));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_INSTALLATION_INSTALL,
                admin(
                        (input, context) -> {
                            InstallRequest request = read(input, InstallRequest.class);
                            return mapper.valueToTree(
                                    coordinator.installFromRelease(
                                            request.pluginId(), request.pluginVersion(),
                                            requireReleaseSource(), requireContextFactory()));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_INSTALLATION_RELEASES_LIST,
                admin(
                        (input, context) ->
                                mapper.valueToTree(
                                        new ReleasePage(requireReleaseSource().listReleases()))));
        handlers.put(
                NodeCodes.PLUGIN_PUBLISHER_KEY_REGISTER,
                admin(
                        (input, context) -> {
                            PublisherKeyRegisterRequest request =
                                    read(input, PublisherKeyRegisterRequest.class);
                            return mapper.valueToTree(
                                    publisherKeyView(
                                            publisherKeys.register(
                                                    request.keyId(),
                                                    request.displayName(),
                                                    request.publicKeyEd25519())));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_PUBLISHER_KEY_LIST,
                admin(
                        (input, context) -> {
                            PublisherKeyListRequest request =
                                    read(input, PublisherKeyListRequest.class);
                            List<PublisherKeyView> items =
                                    publisherKeys.list(request.limit()).stream()
                                            .map(this::publisherKeyView)
                                            .toList();
                            return mapper.valueToTree(new PublisherKeyPage(items));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_PUBLISHER_KEY_REVOKE,
                admin(
                        (input, context) -> {
                            PublisherKeyRevokeRequest request =
                                    read(input, PublisherKeyRevokeRequest.class);
                            return mapper.valueToTree(
                                    publisherKeyView(
                                            publisherKeys.revoke(
                                                    request.keyId(), request.expectedRevision())));
                        }));
        handlers.put(
                NodeCodes.PLUGIN_DOCS_LIST,
                (input, context) -> {
                    PluginIdRequest request = read(input, PluginIdRequest.class);
                    return mapper.valueToTree(packagedDocs.list(request.pluginId()));
                });
        handlers.put(
                NodeCodes.PLUGIN_DOCS_GET,
                (input, context) -> {
                    DocsGetRequest request = read(input, DocsGetRequest.class);
                    return mapper.valueToTree(
                            packagedDocs.get(request.pluginId(), request.docName()));
                });

        gate.register(
                new NodeManifest(
                        "1",
                        PlatformBootstrap.PLUGIN_NODE_ID,
                        NodeCodes.PLUGIN_NODE_TYPE_PATH,
                        entries),
                handlers);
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
        return new NodeManifest.Entry(
                action,
                NodeManifest.Exposure.EXTERNAL,
                NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                schema(inputSchema),
                outputSchema);
    }

    /** SERVICE-callable packaged docs (ADR-0069); still Framework-authorized. */
    private NodeManifest.Entry entryService(
            String action, String inputSchema, JsonNode outputSchema) {
        return new NodeManifest.Entry(
                action,
                NodeManifest.Exposure.EXTERNAL,
                NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                schema(inputSchema),
                outputSchema);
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
        JsonNode result =
                schema(
                        """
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
        JsonNode installation =
                schema(
                        """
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
        ((com.fasterxml.jackson.databind.node.ObjectNode)
                        installation.path("properties").path("status"))
                .set("enum", statusCodes);
        return installation;
    }

    private JsonNode installationPageSchema() {
        JsonNode page =
                schema(
                        """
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
        JsonNode page =
                schema(
                        """
            {"type":"object","additionalProperties":false,
             "required":["items"],
             "properties":{"items":{"type":"array"}}}
            """);
        JsonNode item =
                schema(
                        """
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

    private JsonNode publisherKeySchema() {
        return schema(
                """
            {"type":"object","additionalProperties":false,
             "required":["keyId","displayName","publicKeyEd25519","status","revision",
                         "createdAt","updatedAt","revokedAt"],
             "properties":{
               "keyId":{"type":"string"},
               "displayName":{"type":"string"},
               "publicKeyEd25519":{"type":"string"},
               "status":{"type":"string","enum":["ACTIVE","REVOKED"]},
               "revision":{"type":"integer","minimum":1},
               "createdAt":{"type":"string","format":"date-time"},
               "updatedAt":{"type":"string","format":"date-time"},
               "revokedAt":{"type":["string","null"],"format":"date-time"}}}
            """);
    }

    private JsonNode publisherKeyPageSchema() {
        JsonNode page =
                schema(
                        """
            {"type":"object","additionalProperties":false,
             "required":["items"],
             "properties":{"items":{"type":"array"}}}
            """);
        ((com.fasterxml.jackson.databind.node.ObjectNode) page.path("properties").path("items"))
                .set("items", publisherKeySchema());
        return page;
    }

    private JsonNode docsIndexSchema() {
        return schema(
                """
            {"type":"object","additionalProperties":false,
             "required":["pluginId","pluginVersion","artifactSha256","docs"],
             "properties":{
               "pluginId":{"type":"string"},
               "pluginVersion":{"type":"string"},
               "artifactSha256":{"type":"string","pattern":"^[0-9a-f]{64}$"},
               "docs":{"type":"array","items":{"type":"string","enum":["README.md","AI_CONTRACT.md"]}}}}
            """);
    }

    private JsonNode docsContentSchema() {
        return schema(
                """
            {"type":"object","additionalProperties":false,
             "required":["pluginId","pluginVersion","artifactSha256","docName","content"],
             "properties":{
               "pluginId":{"type":"string"},
               "pluginVersion":{"type":"string"},
               "artifactSha256":{"type":"string","pattern":"^[0-9a-f]{64}$"},
               "docName":{"type":"string","enum":["README.md","AI_CONTRACT.md"]},
               "content":{"type":"string","maxLength":262144}}}
            """);
    }

    private InstallationView installationView(PluginInstallationService.Installation installation) {
        return new InstallationView(
                installation.pluginId(),
                installation.pluginVersion(),
                installation.artifactSha256(),
                installation.status(),
                installation.failureCode(),
                installation.revision(),
                installation.installedAt(),
                installation.updatedAt());
    }

    private PublisherKeyView publisherKeyView(PluginPublisherKeyService.PublisherKey key) {
        return new PublisherKeyView(
                key.keyId(),
                key.displayName(),
                key.publicKeyEd25519(),
                key.status(),
                key.revision(),
                key.createdAt(),
                key.updatedAt(),
                key.revokedAt());
    }

    private record InstallationView(
            String pluginId,
            String pluginVersion,
            String artifactSha256,
            String status,
            String failureCode,
            long revision,
            java.time.OffsetDateTime installedAt,
            java.time.OffsetDateTime updatedAt) {}

    private record InstallationPage(List<InstallationView> items, String nextAfterPluginId) {}

    private record ReleasePage(List<FirstPartyPluginReleaseSource.ReleaseDescriptor> items) {}

    private record PublisherKeyView(
            String keyId,
            String displayName,
            String publicKeyEd25519,
            String status,
            long revision,
            java.time.OffsetDateTime createdAt,
            java.time.OffsetDateTime updatedAt,
            java.time.OffsetDateTime revokedAt) {}

    private record PublisherKeyPage(List<PublisherKeyView> items) {}

    private record GrantCreateRequest(String pluginId, String serviceId, String contractVersion) {}

    private record GrantRevisionRequest(String pluginId, String serviceId, long expectedRevision) {}

    private record GrantRegrantRequest(
            String pluginId, String serviceId, String contractVersion, long expectedRevision) {}

    private record GrantGetRequest(String pluginId, String serviceId) {}

    private record InstallationListRequest(int limit, String afterPluginId) {}

    private record PluginIdRequest(String pluginId) {}

    private record PluginRevisionRequest(String pluginId, long expectedRevision) {}

    private record InstallRequest(String pluginId, String pluginVersion) {}

    private record DocsGetRequest(String pluginId, String docName) {}

    private record PublisherKeyRegisterRequest(
            String keyId, String displayName, String publicKeyEd25519) {}

    private record PublisherKeyListRequest(int limit) {}

    private record PublisherKeyRevokeRequest(String keyId, long expectedRevision) {}

    private JsonNode schema(String value) {
        try {
            return mapper.readTree(value);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Invalid Plugin administration Manifest schema", exception);
        }
    }

    private JsonNode grantSchema() {
        return schema(
                """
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

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }
}
