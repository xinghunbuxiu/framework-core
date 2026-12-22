package io.framework.core.plugin;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 一等业务 store SPI 的归属插件。
 * 共享内核 SPI（如 secret.material）可授予任意已声明的插件；
 * 业务 store SPI 仅允许授予归属 pluginId，避免交叉旁路 Gate。
 */
public final class FirstPartyPluginServiceOwners {
    private static final Set<String> SHARED_KERNEL_SERVICES = Set.of(
        "framework.secret.material",
        "framework.integration.connector-catalog",
        "framework.integration.connection-lookup"
    );

    /** serviceId → owning pluginId */
    private static final Map<String, String> EXCLUSIVE_OWNERS = Map.ofEntries(
        Map.entry("framework.organization.directory", "io.framework.organization"),
        Map.entry("framework.payment.account", "io.framework.payment"),
        Map.entry("framework.integration.connection", "io.framework.integration"),
        Map.entry("framework.event.outbox", "io.framework.event"),
        Map.entry("framework.scheduler.job", "io.framework.scheduler"),
        Map.entry("framework.storage.object", "io.framework.storage"),
        Map.entry("framework.messaging.channel", "io.framework.messaging"),
        Map.entry("framework.workflow.definition", "io.framework.workflow"),
        Map.entry("framework.search.index", "io.framework.search"),
        Map.entry("framework.reporting.report", "io.framework.reporting"),
        Map.entry("framework.ai.model", "io.framework.ai"),
        Map.entry("framework.device.registry", "io.framework.device")
    );

    private FirstPartyPluginServiceOwners() {}

    public static void requireGrantAllowed(String pluginId, String serviceId) {
        if (pluginId == null || serviceId == null)
            throw new IllegalArgumentException("pluginId and serviceId are required");
        if (SHARED_KERNEL_SERVICES.contains(serviceId))
            return;
        String owner = EXCLUSIVE_OWNERS.get(serviceId);
        if (owner == null)
            return;
        if (!owner.equals(pluginId))
            throw new IllegalArgumentException(
                "Service " + serviceId + " may only be granted to owning plugin " + owner);
    }

    /** 若该 pluginId 拥有独占业务 store SPI，返回其 serviceId。 */
    public static Optional<String> exclusiveServiceOwnedBy(String pluginId) {
        if (pluginId == null || pluginId.isBlank())
            return Optional.empty();
        return EXCLUSIVE_OWNERS.entrySet().stream()
            .filter(entry -> entry.getValue().equals(pluginId))
            .map(Map.Entry::getKey)
            .findFirst();
    }

    public static boolean isSharedKernelService(String serviceId) {
        return serviceId != null && SHARED_KERNEL_SERVICES.contains(serviceId);
    }
}
