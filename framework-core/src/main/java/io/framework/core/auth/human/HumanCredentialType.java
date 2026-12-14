package io.framework.core.auth.human;

/** Stable credential_type codes persisted on fw_auth_human_credential. */
public enum HumanCredentialType {
    PASSWORD;

    public String code() {
        return name();
    }
}
