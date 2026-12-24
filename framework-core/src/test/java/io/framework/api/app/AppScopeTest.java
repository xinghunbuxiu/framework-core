package io.framework.api.app;

import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppScopeTest {

    @AfterEach
    void tearDown() {
        AppScope.clear();
    }

    @Test
    void resolveUsesBoundScopeAndRejectsMismatch() {
        UUID node = UUID.fromString("aaaaaaaa-aaaa-bbbb-cccc-dddddddddddd");
        AppScope.enter(new CallerApp(node, "demo.app"));
        assertTrue(AppScope.isBound());
        assertEquals("demo.app", AppScope.resolveOwnerAppCode(null));
        assertEquals("demo.app", AppScope.resolveOwnerAppCode("demo.app"));
        assertThrows(AppScope.AppScopeMismatchException.class,
            () -> AppScope.resolveOwnerAppCode("other.app"));
    }

    @Test
    void unboundRequiresExplicitOwner() {
        assertFalse(AppScope.isBound());
        assertEquals("runner.app", AppScope.resolveOwnerAppCode("runner.app"));
        assertThrows(AppScope.AppScopeRequiredException.class,
            () -> AppScope.resolveOwnerAppCode(null));
    }

    @Test
    void enterIfPresentIgnoresMissingCallerApp() {
        AppScope.enterIfPresent(new AuthenticatedContext(null, null, null, Map.of()));
        assertFalse(AppScope.isBound());
        AuthenticatedContext withApp = new AuthenticatedContext(null, null, null, Map.of(
            CallerApps.ATTR_APP_NODE_ID, "aaaaaaaa-aaaa-bbbb-cccc-dddddddddddd",
            CallerApps.ATTR_APP_CODE, "demo.app"));
        AppScope.enterIfPresent(withApp);
        assertEquals("demo.app", AppScope.requireOwnerAppCode());
    }
}
