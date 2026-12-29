package io.framework.integration.internal;

import io.framework.api.integration.IntegrationConnectorCatalogAccess;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** 进程内 Connector 类型目录（ADR-0160）。不持久化；随插件 ACTIVE 热登记。 */
@Service
public class IntegrationConnectorCatalogService implements IntegrationConnectorCatalogAccess {
    private static final Pattern CONNECTOR_ID =
            Pattern.compile("^[a-z][a-z0-9]*([.][a-z][a-z0-9_-]*)*$");

    private final ConcurrentHashMap<String, ConnectorType> byId = new ConcurrentHashMap<>();

    @Override
    public void register(String contributingPluginId, String connectorId, String displayName) {
        String plugin = requirePluginId(contributingPluginId);
        String id = requireConnectorId(connectorId);
        String name = requireDisplayName(displayName);
        byId.compute(
                id,
                (key, existing) -> {
                    if (existing != null && !existing.contributingPluginId().equals(plugin))
                        throw new IllegalArgumentException(
                                "Connector "
                                        + id
                                        + " is already contributed by "
                                        + existing.contributingPluginId());
                    return new ConnectorType(id, name, plugin);
                });
    }

    @Override
    public void unregisterByPlugin(String contributingPluginId) {
        String plugin = requirePluginId(contributingPluginId);
        byId.entrySet().removeIf(entry -> entry.getValue().contributingPluginId().equals(plugin));
    }

    @Override
    public List<ConnectorType> list() {
        List<ConnectorType> items = new ArrayList<>(byId.values());
        items.sort(Comparator.comparing(ConnectorType::connectorId));
        return List.copyOf(items);
    }

    @Override
    public Optional<ConnectorType> find(String connectorId) {
        if (connectorId == null || connectorId.isBlank()) return Optional.empty();
        return Optional.ofNullable(byId.get(connectorId.trim()));
    }

    @Override
    public boolean isRegistered(String connectorId) {
        return find(connectorId).isPresent();
    }

    private static String requirePluginId(String pluginId) {
        if (pluginId == null || pluginId.isBlank())
            throw new IllegalArgumentException("contributingPluginId is required");
        return pluginId.trim();
    }

    private static String requireConnectorId(String connectorId) {
        if (connectorId == null || connectorId.isBlank())
            throw new IllegalArgumentException("connectorId is required");
        String id = connectorId.trim();
        if (!CONNECTOR_ID.matcher(id).matches())
            throw new IllegalArgumentException("Invalid connectorId");
        return id;
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank())
            throw new IllegalArgumentException("displayName is required");
        String name = displayName.trim();
        if (name.length() > 200) throw new IllegalArgumentException("displayName too long");
        return name;
    }
}
