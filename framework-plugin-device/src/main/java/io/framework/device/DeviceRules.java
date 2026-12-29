package io.framework.device;

import io.framework.api.device.DeviceAccess;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** 设备 resolve：调用方有序 scopeRefs 先命中者胜；不内置组织树（ADR-0101 / ADR-0038）。 */
public final class DeviceRules {
    private DeviceRules() {}

    public static String requireKind(String deviceKind) {
        if (deviceKind == null || deviceKind.isBlank())
            throw new IllegalArgumentException("deviceKind is required");
        String kind = deviceKind.trim().toUpperCase(Locale.ROOT);
        if (!Set.of(
                        DeviceAccess.KIND_TERMINAL,
                        DeviceAccess.KIND_PRINTER,
                        DeviceAccess.KIND_SCANNER,
                        DeviceAccess.KIND_GATEWAY,
                        DeviceAccess.KIND_OTHER)
                .contains(kind))
            throw new IllegalArgumentException(
                    "deviceKind must be TERMINAL|PRINTER|SCANNER|GATEWAY|OTHER");
        return kind;
    }

    public record ResolveOutcome(
            boolean configured, String reasonCode, DeviceAccess.Device device) {}

    public static ResolveOutcome resolve(
            List<DeviceAccess.Device> kindActiveDevices,
            List<String> preferredDeviceIdsInScopeOrder) {
        Objects.requireNonNull(kindActiveDevices, "kindActiveDevices");
        if (preferredDeviceIdsInScopeOrder != null) {
            for (String preferredId : preferredDeviceIdsInScopeOrder) {
                if (preferredId == null || preferredId.isBlank()) continue;
                for (DeviceAccess.Device device : kindActiveDevices) {
                    if (preferredId.equals(device.deviceId()))
                        return new ResolveOutcome(true, "BOUND", device);
                }
            }
        }
        return new ResolveOutcome(false, "UNBOUND", null);
    }
}
