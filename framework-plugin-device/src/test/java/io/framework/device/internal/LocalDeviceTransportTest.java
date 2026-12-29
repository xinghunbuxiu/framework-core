package io.framework.device.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.device.DeviceAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class LocalDeviceTransportTest {

    @Test
    void acksLocalExternalRef() throws Exception {
        DeviceRegistryService devices = mock(DeviceRegistryService.class);
        ObjectMapper mapper = new ObjectMapper();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(devices.findActive("dev.local", "app.demo"))
                .thenReturn(
                        Optional.of(
                                new DeviceAccess.Device(
                                        "dev.local",
                                        "Local",
                                        "TERMINAL",
                                        "local:sim-1",
                                        null,
                                        "app.demo",
                                        null,
                                        "ACTIVE",
                                        "ONLINE",
                                        now,
                                        1L,
                                        now,
                                        now)));
        LocalDeviceTransport transport = new LocalDeviceTransport(devices, mapper);
        DeviceAccess.Command command =
                new DeviceAccess.Command(
                        "cmd_1",
                        "dev.local",
                        "app.demo",
                        "PRINT",
                        "{}",
                        null,
                        "ACCEPTED",
                        1L,
                        now,
                        now);

        JsonNode result = mapper.readTree(transport.deliver(command));
        assertEquals("local", result.path("transport").asText());
        assertTrue(result.path("acked").asBoolean());
        assertEquals("cmd_1", result.path("commandId").asText());
    }

    @Test
    void blocksNonLocalExternalRef() {
        DeviceRegistryService devices = mock(DeviceRegistryService.class);
        ObjectMapper mapper = new ObjectMapper();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(devices.findActive("dev.hw", "app.demo"))
                .thenReturn(
                        Optional.of(
                                new DeviceAccess.Device(
                                        "dev.hw",
                                        "HW",
                                        "PRINTER",
                                        "mqtt://broker/device",
                                        null,
                                        "app.demo",
                                        null,
                                        "ACTIVE",
                                        "ONLINE",
                                        now,
                                        1L,
                                        now,
                                        now)));
        LocalDeviceTransport transport = new LocalDeviceTransport(devices, mapper);
        DeviceAccess.Command command =
                new DeviceAccess.Command(
                        "cmd_2",
                        "dev.hw",
                        "app.demo",
                        "PRINT",
                        "{}",
                        null,
                        "ACCEPTED",
                        1L,
                        now,
                        now);

        IllegalStateException error =
                assertThrows(IllegalStateException.class, () -> transport.deliver(command));
        assertTrue(error.getMessage().contains("BLOCKED"));
    }
}
