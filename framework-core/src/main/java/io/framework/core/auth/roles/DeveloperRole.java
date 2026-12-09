package io.framework.core.auth.roles;

import io.framework.api.auth.FrameworkRoleDefinition;

/**
 * Framework-owned developer role definition.
 * Concrete permissions are declared against registered Node actions as those
 * developer Nodes are implemented; an empty declaration grants nothing.
 */
@FrameworkRoleDefinition(
    code = "DEVELOPER",
    name = "Developer",
    description = "Develops and manages authorized Framework integrations"
)
public final class DeveloperRole {
    private DeveloperRole() {}
}
