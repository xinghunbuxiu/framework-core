package io.framework.core.auth.authorization;

import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Sandbox resolver when either the new App DX flag or the legacy test flag is on (ADR-0110).
 */
final class AppManifestSandboxEnabledCondition extends AnyNestedCondition {
    AppManifestSandboxEnabledCondition() {
        super(ConfigurationPhase.REGISTER_BEAN);
    }

    @ConditionalOnProperty(prefix = "framework.auth.app-manifest-sandbox",
        name = "enabled", havingValue = "true")
    static final class NewFlag {}

    @ConditionalOnProperty(prefix = "framework.auth.test-app-manifest-resolver",
        name = "enabled", havingValue = "true")
    static final class LegacyFlag {}
}
