package io.framework.core.auth.roles;

import io.framework.api.auth.FrameworkRoleDefinition;

/**
 * Framework-owned platform administrator role definition.
 * Concrete permissions are declared against registered Node actions as those
 * administrative Nodes are implemented; an empty declaration grants nothing.
 */
@FrameworkRoleDefinition(
    code = "PLATFORM_ADMINISTRATOR",
    name = "Platform Administrator",
    description = "Manages Framework platform configuration and governance"
)
public final class PlatformAdministratorRole {
    private PlatformAdministratorRole() {}
}
