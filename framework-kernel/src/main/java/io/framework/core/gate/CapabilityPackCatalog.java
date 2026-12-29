package io.framework.core.gate;

import io.framework.api.node.NodeManifest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Frozen App capability packs (ADR-0109 / ADR-0111). Incomplete packs never expose a partial action
 * recipe.
 */
public final class CapabilityPackCatalog {
    public static final List<PackDefinition> DEFINITIONS = loadDefinitions();

    private static List<PackDefinition> loadDefinitions() {
        String resource = "META-INF/framework/capability-packs.json";
        List<PackDefinition> definitions = new ArrayList<>();
        com.fasterxml.jackson.databind.ObjectMapper mapper =
                new com.fasterxml.jackson.databind.ObjectMapper();
        try {
            var resources = CapabilityPackCatalog.class.getClassLoader().getResources(resource);
            while (resources.hasMoreElements()) {
                try (var input = resources.nextElement().openStream()) {
                    byte[] bytes = input.readNBytes(256 * 1024 + 1);
                    if (bytes.length > 256 * 1024)
                        throw new IllegalStateException(
                                "Capability pack declaration exceeds limit");
                    PackDefinition[] declared = mapper.readValue(bytes, PackDefinition[].class);
                    definitions.addAll(List.of(declared));
                }
            }
            return List.copyOf(definitions);
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("Cannot read deployment capability packs", exception);
        }
    }

    private static final Map<String, PackDefinition> BY_ID;

    static {
        Map<String, PackDefinition> index = new LinkedHashMap<>();
        for (PackDefinition definition : DEFINITIONS) {
            if (index.put(definition.id(), definition) != null)
                throw new IllegalStateException("Duplicate capability pack id: " + definition.id());
        }
        BY_ID = Map.copyOf(index);
    }

    private CapabilityPackCatalog() {}

    public static Optional<PackDefinition> find(String packId) {
        if (packId == null || packId.isBlank()) return Optional.empty();
        return Optional.ofNullable(BY_ID.get(packId.trim()));
    }

    public static PackDefinition require(String packId) {
        return find(packId)
                .orElseThrow(
                        () -> new IllegalArgumentException("Unknown capability pack: " + packId));
    }

    public static String capabilityOf(String actionId) {
        if (actionId == null || actionId.isBlank())
            throw new IllegalArgumentException("actionId is required");
        String normalized = actionId.trim().toLowerCase(Locale.ROOT);
        int dot = normalized.indexOf('.');
        if (dot <= 0 || dot == normalized.length() - 1)
            throw new IllegalArgumentException("Action id has no capability segment: " + actionId);
        return normalized.substring(0, dot);
    }

    public static boolean isAppRequestable(NodeManifest.Entry declaration) {
        return declaration != null
                && declaration.exposure() == NodeManifest.Exposure.EXTERNAL
                && declaration.clientAuthentication() == NodeManifest.Requirement.REQUIRED
                && declaration.authorization() == NodeManifest.Requirement.REQUIRED;
    }

    public static List<PackProjection> projectAll(
            List<GateRegistry.RegisteredEntry> activeExternal) {
        List<PackProjection> packs = new ArrayList<>(DEFINITIONS.size());
        for (PackDefinition definition : DEFINITIONS)
            packs.add(project(definition, activeExternal));
        return List.copyOf(packs);
    }

    public static PackProjection project(
            PackDefinition definition, List<GateRegistry.RegisteredEntry> activeExternal) {
        Objects.requireNonNull(definition, "definition");
        List<GateRegistry.RegisteredEntry> entries =
                activeExternal == null ? List.of() : List.copyOf(activeExternal);

        Set<String> presentCapabilities = new TreeSet<>();
        for (GateRegistry.RegisteredEntry entry : entries)
            presentCapabilities.add(capabilityOf(entry.declaration().action()));

        List<String> missing = new ArrayList<>();
        for (String capability : definition.capabilities()) {
            if (!presentCapabilities.contains(capability)) missing.add(capability);
        }
        boolean complete = missing.isEmpty();
        if (!complete)
            return new PackProjection(
                    definition.id(),
                    definition.capabilities(),
                    false,
                    List.copyOf(missing),
                    List.of(),
                    List.of());

        Set<String> required = new LinkedHashSet<>(definition.capabilities());
        List<String> actions = new ArrayList<>();
        List<String> requestable = new ArrayList<>();
        for (GateRegistry.RegisteredEntry entry : entries) {
            String action = entry.declaration().action();
            if (!required.contains(capabilityOf(action))) continue;
            actions.add(action);
            if (isAppRequestable(entry.declaration())) requestable.add(action);
        }
        actions.sort(String::compareTo);
        requestable.sort(String::compareTo);
        return new PackProjection(
                definition.id(),
                definition.capabilities(),
                true,
                List.of(),
                List.copyOf(actions),
                List.copyOf(requestable));
    }

    public record PackDefinition(String id, List<String> capabilities) {
        public PackDefinition {
            if (id == null || id.isBlank())
                throw new IllegalArgumentException("pack id is required");
            id = id.trim();
            if (capabilities == null || capabilities.isEmpty())
                throw new IllegalArgumentException("pack capabilities are required");
            capabilities = List.copyOf(capabilities);
            for (String capability : capabilities) {
                if (capability == null || capability.isBlank())
                    throw new IllegalArgumentException("pack capability must be non-blank");
            }
        }
    }

    /**
     * @param actions all active EXTERNAL actions under pack capabilities when complete
     * @param requestableActions App-requestable subset (SERVICE + authorization REQUIRED)
     */
    public record PackProjection(
            String id,
            List<String> capabilities,
            boolean complete,
            List<String> missingCapabilities,
            List<String> actions,
            List<String> requestableActions) {
        public PackProjection {
            Objects.requireNonNull(id, "id");
            capabilities = List.copyOf(Objects.requireNonNull(capabilities, "capabilities"));
            missingCapabilities =
                    List.copyOf(Objects.requireNonNull(missingCapabilities, "missingCapabilities"));
            actions = List.copyOf(Objects.requireNonNull(actions, "actions"));
            requestableActions =
                    List.copyOf(Objects.requireNonNull(requestableActions, "requestableActions"));
            if (complete && !missingCapabilities.isEmpty())
                throw new IllegalArgumentException(
                        "complete pack cannot list missing capabilities");
            if (!complete && !actions.isEmpty())
                throw new IllegalArgumentException("incomplete pack must not expose actions");
            if (!complete && !requestableActions.isEmpty())
                throw new IllegalArgumentException(
                        "incomplete pack must not expose requestable actions");
        }
    }
}
