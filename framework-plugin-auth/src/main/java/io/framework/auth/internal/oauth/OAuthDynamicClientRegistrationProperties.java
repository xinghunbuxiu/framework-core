package io.framework.auth.internal.oauth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Explicit opt-in policy for the unauthenticated RFC 7591 registration endpoint. */
@ConfigurationProperties(prefix = "framework.auth.oauth.dynamic-registration")
public class OAuthDynamicClientRegistrationProperties {
    private boolean enabled;
    private Duration window = Duration.ofMinutes(1);
    private int maxAttemptsPerWindow = 60;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Duration getWindow() {
        return window;
    }

    public void setWindow(Duration window) {
        if (window == null
                || window.isZero()
                || window.isNegative()
                || window.compareTo(Duration.ofHours(1)) > 0)
            throw new IllegalArgumentException(
                    "OAuth dynamic registration window must be between 1ns and 1h");
        this.window = window;
    }

    public int getMaxAttemptsPerWindow() {
        return maxAttemptsPerWindow;
    }

    public void setMaxAttemptsPerWindow(int maxAttemptsPerWindow) {
        if (maxAttemptsPerWindow < 1 || maxAttemptsPerWindow > 10_000)
            throw new IllegalArgumentException(
                    "OAuth dynamic registration max attempts must be 1..10000");
        this.maxAttemptsPerWindow = maxAttemptsPerWindow;
    }
}
