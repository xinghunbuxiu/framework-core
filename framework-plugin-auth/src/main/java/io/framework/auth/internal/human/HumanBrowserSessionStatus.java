package io.framework.auth.internal.human;

/** Stable browser-session API status codes returned by HUMAN browser session endpoints. */
public enum HumanBrowserSessionStatus {
    ACTIVE,
    SIGNED_OUT;

    public String code() {
        return name();
    }
}
