package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeStatus;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class PlatformRoleCatalogRegistrar {
    private static final String CATALOG_RESOURCE = "platform-role-catalog.json";
    private static final String PLATFORM_ADMINISTRATOR_KEY = "platform-administrator";
    private static final String PLATFORM_DEVELOPER_KEY = "platform-developer";
    private static final int SUPPORTED_SCHEMA_VERSION = 1;

    private final NodeService nodes;
    private final NodeRepository nodeRepository;
    private final PlatformRoleCatalogRepository catalog;
    private final ObjectMapper mapper;

    public PlatformRoleCatalogRegistrar(
            NodeService nodes,
            NodeRepository nodeRepository,
            PlatformRoleCatalogRepository catalog,
            ObjectMapper mapper) {
        this.nodes = nodes;
        this.nodeRepository = nodeRepository;
        this.catalog = catalog;
        this.mapper = mapper;
    }

    @Transactional
    public void reconcile() {
        catalog.acquireCatalogLock();
        JsonNode document = loadCatalog();
        if (!document.isObject()
                || document.size() != 2
                || !document.path("schemaVersion").canConvertToInt()
                || document.path("schemaVersion").intValue() != SUPPORTED_SCHEMA_VERSION
                || !document.path("roles").isArray()) {
            throw new IllegalStateException(
                    "Platform role catalog has an unsupported or malformed schema");
        }

        Set<String> keys = new HashSet<>();
        Set<UUID> nodeIds = new HashSet<>();
        for (JsonNode role : document.path("roles")) {
            Definition definition = parseDefinition(role);
            if (!keys.add(definition.key()) || !nodeIds.add(definition.nodeId()))
                throw new IllegalStateException(
                        "Platform role catalog contains duplicate role identity");
        }
        if (!keys.equals(Set.of(PLATFORM_ADMINISTRATOR_KEY, PLATFORM_DEVELOPER_KEY)))
            throw new IllegalStateException(
                    "Platform role catalog must declare Platform Administrator and Developer");
        for (var registered : catalog.findAll()) {
            if (!keys.contains(registered.roleKey()))
                throw new IllegalStateException(
                        "Registered platform role is missing from the reviewed catalog: "
                                + registered.roleKey());
        }
        for (JsonNode role : document.path("roles")) reconcile(parseDefinition(role));
    }

    private void reconcile(Definition definition) {
        var byKey = catalog.findByKey(definition.key());
        var byNode = catalog.findByNodeId(definition.nodeId());
        if (byKey.isPresent() || byNode.isPresent()) {
            if (byKey.isEmpty()
                    || byNode.isEmpty()
                    || !byKey.get().equals(byNode.get())
                    || !definition.key().equals(byKey.get().roleKey())
                    || !definition.nodeId().equals(byKey.get().roleNodeId())) {
                throw new IllegalStateException(
                        "Platform role catalog identity mapping conflicts: " + definition.key());
            }
            if (definition.catalogVersion() != byKey.get().catalogVersion())
                throw new IllegalStateException(
                        "Platform role catalog version differs from persisted registration: "
                                + definition.key());
            assertNodeMatches(definition);
            return;
        }

        var existing = nodeRepository.find(definition.nodeId());
        if (existing.isEmpty()) {
            NodeDtos.NodeView pending =
                    nodes.createPlatformManaged(
                            definition.nodeId(),
                            new NodeDtos.CreateRequest(
                                    PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                                    PlatformBootstrap.PLATFORM_NODE_ID,
                                    PlatformBootstrap.PLATFORM_NODE_ID,
                                    definition.name(),
                                    definition.description()));
            nodes.activatePending(pending.id(), pending.revision());
        }
        assertNodeMatches(definition);
        catalog.insert(definition.key(), definition.nodeId(), definition.catalogVersion());
    }

    private void assertNodeMatches(Definition definition) {
        NodeDtos.NodeView node =
                nodeRepository
                        .find(definition.nodeId())
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Platform role Node is missing: "
                                                        + definition.key()));
        if (!PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(node.typeId())
                || !definition.name().equals(node.name())
                || !NodeStatus.ACTIVE.matches(node.status())
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(node.ownerNodeId())
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(node.parentNodeId())
                || !definition.description().equals(node.description())) {
            throw new IllegalStateException(
                    "Platform role Node conflicts with its reviewed catalog declaration: "
                            + definition.key());
        }
    }

    private Definition parseDefinition(JsonNode role) {
        if (!role.isObject()
                || role.size() != 5
                || !role.path("key").isTextual()
                || !role.path("nodeId").isTextual()
                || !role.path("catalogVersion").canConvertToInt()
                || !role.path("name").isTextual()
                || !role.path("description").isTextual()) {
            throw new IllegalStateException("Platform role catalog entry is malformed");
        }
        String key = role.path("key").asText();
        String name = role.path("name").asText();
        String description = role.path("description").asText();
        int version = role.path("catalogVersion").intValue();
        if (!key.matches("[a-z][a-z0-9-]{1,79}")
                || name.isBlank()
                || !name.equals(name.trim())
                || name.length() > 200
                || description.isBlank()
                || version < 1) {
            throw new IllegalStateException("Platform role catalog entry contains invalid values");
        }
        try {
            UUID nodeId = UUID.fromString(role.path("nodeId").asText());
            if (PLATFORM_ADMINISTRATOR_KEY.equals(key)
                    && !PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID.equals(nodeId))
                throw new IllegalStateException(
                        "Platform Administrator catalog identity differs from its reserved Node ID");
            return new Definition(key, nodeId, version, name, description);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "Platform role catalog Node ID is not a UUID: " + key, exception);
        }
    }

    private JsonNode loadCatalog() {
        try (var input = new ClassPathResource(CATALOG_RESOURCE).getInputStream()) {
            return mapper.readTree(input);
        } catch (IOException exception) {
            throw new IllegalStateException(
                    "Cannot read reviewed platform role catalog", exception);
        }
    }

    private record Definition(
            String key, UUID nodeId, int catalogVersion, String name, String description) {}
}
