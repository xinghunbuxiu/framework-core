package io.framework.core.plugin;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Stable status codes persisted on fw_plugin_installation. */
public enum PluginInstallationStatus {
    STAGED,
    PROVISIONED,
    STARTED,
    ACTIVE,
    DISABLING,
    DISABLED,
    UNINSTALLING,
    FAILED;

    private static final Map<String, PluginInstallationStatus> BY_CODE =
            Arrays.stream(values())
                    .collect(
                            Collectors.toUnmodifiableMap(
                                    PluginInstallationStatus::code, status -> status));

    private static final Set<String> CODES = BY_CODE.keySet();

    private static final Map<PluginInstallationStatus, Set<PluginInstallationStatus>> TRANSITIONS =
            buildTransitions();

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }

    public static java.util.List<String> codes() {
        return Arrays.stream(values()).map(PluginInstallationStatus::code).toList();
    }

    public static boolean isKnown(String raw) {
        return raw != null && CODES.contains(raw);
    }

    public static PluginInstallationStatus require(String raw) {
        if (raw == null || raw.isBlank())
            throw new IllegalArgumentException("Plugin installation status is required");
        PluginInstallationStatus status = BY_CODE.get(raw);
        if (status == null)
            throw new IllegalArgumentException("Unknown plugin installation status: " + raw);
        return status;
    }

    public boolean canTransitionTo(PluginInstallationStatus target) {
        return TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }

    public static Map<PluginInstallationStatus, Set<PluginInstallationStatus>> transitions() {
        return TRANSITIONS;
    }

    private static Map<PluginInstallationStatus, Set<PluginInstallationStatus>> buildTransitions() {
        Map<PluginInstallationStatus, Set<PluginInstallationStatus>> map =
                new EnumMap<>(PluginInstallationStatus.class);
        map.put(STAGED, EnumSet.of(PROVISIONED, FAILED, UNINSTALLING));
        map.put(PROVISIONED, EnumSet.of(STARTED, FAILED, UNINSTALLING));
        map.put(STARTED, EnumSet.of(ACTIVE, FAILED, UNINSTALLING));
        map.put(ACTIVE, EnumSet.of(DISABLING, FAILED, UNINSTALLING));
        map.put(DISABLING, EnumSet.of(DISABLED, FAILED, UNINSTALLING));
        map.put(DISABLED, EnumSet.of(STARTED, FAILED, UNINSTALLING));
        map.put(FAILED, EnumSet.of(UNINSTALLING));
        // First-party reinstall reuses the audit row: UNINSTALLING -> STAGED with a new artifact.
        map.put(UNINSTALLING, EnumSet.of(STAGED));
        Map<PluginInstallationStatus, Set<PluginInstallationStatus>> immutable =
                new EnumMap<>(PluginInstallationStatus.class);
        map.forEach((status, targets) -> immutable.put(status, Set.copyOf(targets)));
        return Map.copyOf(immutable);
    }
}
