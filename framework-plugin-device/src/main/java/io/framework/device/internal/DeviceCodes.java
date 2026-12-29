package io.framework.device.internal;

import io.framework.api.device.DeviceAccess;
import java.util.Set;

public final class DeviceCodes {
    public static final String STATUS_ACTIVE = DeviceAccess.STATUS_ACTIVE;
    public static final String STATUS_DISABLED = DeviceAccess.STATUS_DISABLED;

    public static final String PRESENCE_UNKNOWN = DeviceAccess.PRESENCE_UNKNOWN;
    public static final String PRESENCE_ONLINE = DeviceAccess.PRESENCE_ONLINE;
    public static final String PRESENCE_OFFLINE = DeviceAccess.PRESENCE_OFFLINE;

    public static final String COMMAND_ACCEPTED = DeviceAccess.COMMAND_ACCEPTED;
    public static final String COMMAND_DISPATCHED = DeviceAccess.COMMAND_DISPATCHED;
    public static final String COMMAND_COMPLETED = DeviceAccess.COMMAND_COMPLETED;
    public static final String COMMAND_FAILED = DeviceAccess.COMMAND_FAILED;

    /** Core {@code fw_node_relation} type for device USES materialization (ADR-0105). */
    public static final String RELATION_USES = "USES";

    public static final Set<String> KINDS =
            Set.of(
                    DeviceAccess.KIND_TERMINAL,
                    DeviceAccess.KIND_PRINTER,
                    DeviceAccess.KIND_SCANNER,
                    DeviceAccess.KIND_GATEWAY,
                    DeviceAccess.KIND_OTHER);

    public static final Set<String> PRESENCES =
            Set.of(PRESENCE_UNKNOWN, PRESENCE_ONLINE, PRESENCE_OFFLINE);

    private DeviceCodes() {}
}
