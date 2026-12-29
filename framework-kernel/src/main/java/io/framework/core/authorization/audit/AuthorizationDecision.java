package io.framework.core.authorization.audit;

/** Stable decision codes persisted on fw_authz_decision_event.decision. */
public enum AuthorizationDecision {
    ALLOW,
    DENY;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
