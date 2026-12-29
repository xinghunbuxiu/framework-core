package io.framework.core.authorization;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppManifestResolver;
import io.framework.api.app.AppManifestSnapshot;
import io.framework.core.gate.GateRegistry;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;

/**
 * Developer / isolated-deployment App Manifest projection (ADR-0110). Not a production registry.
 */
public final class DevSandboxAppManifestResolver implements AppManifestResolver {
    public static final String SANDBOX_VERSION = "sandbox-1";
    public static final String SANDBOX_HASH = "a".repeat(64);
    public static final String ACTION_APP_REQUEST_SUBMIT = "auth.app-action-request.submit";

    private final GateRegistry gate;
    private final Map<UUID, AppEntry> apps;
    private final boolean openMode;
    private final boolean globalIncludeAllExternal;

    private DevSandboxAppManifestResolver(
            GateRegistry gate,
            Map<UUID, AppEntry> apps,
            boolean openMode,
            boolean globalIncludeAllExternal) {
        this.gate = gate;
        this.apps = Map.copyOf(apps);
        this.openMode = openMode;
        this.globalIncludeAllExternal = globalIncludeAllExternal;
    }

    public static DevSandboxAppManifestResolver open(GateRegistry gate) {
        return new DevSandboxAppManifestResolver(gate, Map.of(), true, true);
    }

    public static DevSandboxAppManifestResolver fromManifestFile(GateRegistry gate, String location)
            throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode root;
        Path path = Path.of(location);
        if (Files.isRegularFile(path)) {
            try (InputStream in = Files.newInputStream(path)) {
                root = mapper.readTree(in);
            }
        } else {
            Resource resource = new DefaultResourceLoader().getResource(location);
            if (!resource.exists())
                throw new IOException("App Manifest sandbox file not found: " + location);
            try (InputStream in = resource.getInputStream()) {
                root = mapper.readTree(in);
            }
        }
        boolean includeAll = root.path("includeAllExternalActions").asBoolean(false);
        Map<UUID, AppEntry> apps = new HashMap<>();
        JsonNode appsNode = root.get("apps");
        if (appsNode != null && appsNode.isObject()) {
            Iterator<String> names = appsNode.fieldNames();
            while (names.hasNext()) {
                String key = names.next();
                UUID appId = UUID.fromString(key.trim());
                JsonNode entry = appsNode.get(key);
                String version = textOr(entry, "manifestVersion", SANDBOX_VERSION);
                String hash = textOr(entry, "manifestHash", SANDBOX_HASH).toLowerCase(Locale.ROOT);
                Set<String> permissions = new HashSet<>();
                JsonNode perms = entry.get("permissions");
                if (perms != null && perms.isArray()) {
                    for (JsonNode p : perms) {
                        if (p != null && p.isTextual() && !p.asText().isBlank())
                            permissions.add(p.asText().trim());
                    }
                }
                boolean entryIncludeAll =
                        entry.path("includeAllExternalActions").asBoolean(includeAll);
                apps.put(
                        appId,
                        new AppEntry(version, hash, Set.copyOf(permissions), entryIncludeAll));
            }
        }
        if (apps.isEmpty())
            throw new IOException("App Manifest sandbox file has no apps entries: " + location);
        return new DevSandboxAppManifestResolver(gate, apps, false, includeAll);
    }

    @Override
    public Optional<AppManifestSnapshot> resolveCurrent(UUID appNodeId) {
        if (appNodeId == null) return Optional.empty();
        if (openMode) {
            return Optional.of(
                    new AppManifestSnapshot(
                            appNodeId, SANDBOX_VERSION, openPermissions(), SANDBOX_HASH));
        }
        AppEntry entry = apps.get(appNodeId);
        if (entry == null) return Optional.empty();
        Set<String> permissions = new HashSet<>(entry.permissions());
        permissions.add(ACTION_APP_REQUEST_SUBMIT);
        if (entry.includeAllExternal() || globalIncludeAllExternal)
            permissions.addAll(externalActionIds());
        return Optional.of(
                new AppManifestSnapshot(appNodeId, entry.version(), permissions, entry.hash()));
    }

    private Set<String> openPermissions() {
        Set<String> permissions = new HashSet<>();
        permissions.add(ACTION_APP_REQUEST_SUBMIT);
        permissions.addAll(externalActionIds());
        return permissions;
    }

    private Set<String> externalActionIds() {
        return new HashSet<>(
                gate.externalEntries().stream()
                        .map(entry -> entry.declaration().action())
                        .toList());
    }

    private static String textOr(JsonNode node, String field, String fallback) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) return fallback;
        return value.asText().trim();
    }

    private record AppEntry(
            String version, String hash, Set<String> permissions, boolean includeAllExternal) {}
}
