package io.framework.api.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.framework.api.security.AuthenticatedContext;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CallerAppsTest {
    private static final UUID APP_NODE = UUID.fromString("00000000-0000-4000-8000-000000000111");

    @Test
    void requireReadsTrustedAttributes() {
        AuthenticatedContext context =
                new AuthenticatedContext(
                        null,
                        null,
                        null,
                        Map.of(
                                CallerApps.ATTR_APP_NODE_ID,
                                APP_NODE.toString(),
                                CallerApps.ATTR_APP_CODE,
                                "demo.app"));
        CallerApp caller = CallerApps.require(context);
        assertEquals(APP_NODE, caller.appNodeId());
        assertEquals("demo.app", caller.ownerAppCode());
    }

    @Test
    void requireOwnerAppCodeRejectsMismatch() {
        AuthenticatedContext context =
                new AuthenticatedContext(
                        null,
                        null,
                        null,
                        Map.of(
                                CallerApps.ATTR_APP_NODE_ID,
                                APP_NODE.toString(),
                                CallerApps.ATTR_APP_CODE,
                                "demo.app"));
        assertThrows(
                CallerApps.CallerAppMismatchException.class,
                () -> CallerApps.requireOwnerAppCode(context, "other.app"));
        assertEquals("demo.app", CallerApps.requireOwnerAppCode(context, "demo.app"));
        assertEquals("demo.app", CallerApps.requireOwnerAppCode(context, null));
    }

    @Test
    void findEmptyWithoutAttributes() {
        assertTrue(CallerApps.find(new AuthenticatedContext(null, null, null, Map.of())).isEmpty());
    }
}
