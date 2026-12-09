package io.framework.api.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Target;

/**
 * Declares one exact Framework action granted by a built-in platform role definition.
 * This is build-time metadata, not a runtime authorization grant.
 */
@Target(ElementType.TYPE_USE)
public @interface FrameworkRolePermission {
    String action();
}
