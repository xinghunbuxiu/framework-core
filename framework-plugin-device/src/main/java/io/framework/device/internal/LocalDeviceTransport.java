package io.framework.device.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.device.DeviceAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.stereotype.Component;

/**
 * 本地设备传输：仅当设备 {@code externalRef} 以 {@code local:} 开头时模拟投递 ACK（ADR-0137/0156）。 不是 MQTT/厂商协议；非 local
 * 设备 fail-closed BLOCKED。
 */
@Component
public class LocalDeviceTransport {
    public static final String LOCAL_PREFIX = "local:";

    private final DeviceAccess devices;
    private final ObjectMapper mapper;

    public LocalDeviceTransport(DeviceRegistryService devices, ObjectMapper mapper) {
        this.devices = devices;
        this.mapper = mapper;
    }

    public String deliver(DeviceAccess.Command command) {
        if (command == null) throw new IllegalArgumentException("command is required");
        DeviceAccess.Device device =
                devices.findActive(command.deviceId(), command.ownerAppCode())
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "device inactive: " + command.deviceId()));
        String externalRef = device.externalRef() == null ? "" : device.externalRef().trim();
        if (!externalRef.startsWith(LOCAL_PREFIX)) {
            throw new IllegalStateException(
                    "No device transport configured for externalRef="
                            + externalRef
                            + " (BLOCKED until adapter/credentials exist)");
        }
        ObjectNode result = mapper.createObjectNode();
        result.put("transport", "local");
        result.put("externalRef", externalRef);
        result.put("deviceId", device.deviceId());
        result.put("commandId", command.commandId());
        result.put("commandType", command.commandType());
        result.put("acked", true);
        result.put("deliveredAt", OffsetDateTime.now(ZoneOffset.UTC).toString());
        return result.toString();
    }
}
