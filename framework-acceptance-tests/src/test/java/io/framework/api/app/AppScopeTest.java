package io.framework.api.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.framework.api.security.AuthenticatedContext;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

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
        assertThrows(
                AppScope.AppScopeMismatchException.class,
                () -> AppScope.resolveOwnerAppCode("other.app"));
    }

    @Test
    void unboundRequiresExplicitOwner() {
        assertFalse(AppScope.isBound());
        assertEquals("runner.app", AppScope.resolveOwnerAppCode("runner.app"));
        assertThrows(
                AppScope.AppScopeRequiredException.class, () -> AppScope.resolveOwnerAppCode(null));
    }

    @Test
    void enterIfPresentIgnoresMissingCallerApp() {
        AppScope.enterIfPresent(new AuthenticatedContext(null, null, null, Map.of()));
        assertFalse(AppScope.isBound());
        AuthenticatedContext withApp =
                new AuthenticatedContext(
                        null,
                        null,
                        null,
                        Map.of(
                                CallerApps.ATTR_APP_NODE_ID, "aaaaaaaa-aaaa-bbbb-cccc-dddddddddddd",
                                CallerApps.ATTR_APP_CODE, "demo.app"));
        AppScope.enterIfPresent(withApp);
        assertEquals("demo.app", AppScope.requireOwnerAppCode());
    }

    @Test
    void openIsolatesMissingCallerAndRestoresPreviousScope() {
        CallerApp previous =
                new CallerApp(UUID.fromString("aaaaaaaa-aaaa-bbbb-cccc-dddddddddddd"), "outer.app");
        AppScope.enter(previous);

        try (AppScope.Scope ignored =
                AppScope.open(new AuthenticatedContext(null, null, null, Map.of()))) {
            assertFalse(AppScope.isBound());
        }

        assertEquals(previous, AppScope.current().orElseThrow());
    }

    @Test
    void nestedOpenRestoresOuterCallerAndIsIdempotentOnClose() {
        CallerApp outer =
                new CallerApp(UUID.fromString("aaaaaaaa-aaaa-bbbb-cccc-dddddddddddd"), "outer.app");
        AuthenticatedContext innerContext =
                new AuthenticatedContext(
                        null,
                        null,
                        null,
                        Map.of(
                                CallerApps.ATTR_APP_NODE_ID, "bbbbbbbb-bbbb-cccc-dddd-eeeeeeeeeeee",
                                CallerApps.ATTR_APP_CODE, "inner.app"));
        AppScope.enter(outer);

        AppScope.Scope scope = AppScope.open(innerContext);
        assertEquals("inner.app", AppScope.requireOwnerAppCode());
        scope.close();
        scope.close();

        assertEquals(outer, AppScope.current().orElseThrow());
    }
}
