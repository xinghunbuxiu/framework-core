package io.framework.api.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a built-in Framework platform role.
 *
 * The annotation processor emits metadata for the runtime registrar. It does not
 * create a role assignment or authorize a HUMAN identity.
 */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface FrameworkRoleDefinition {
    String code();
    String name();
    String description() default "";
    Permission[] permissions() default {};

    @Retention(RetentionPolicy.SOURCE)
    @Target({})
    @interface Permission {
        String action();
    }
}
