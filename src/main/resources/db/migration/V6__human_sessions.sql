CREATE TABLE fw_auth_human_session (
    id UUID PRIMARY KEY,
    human_identity_node_id UUID NOT NULL,
    human_credential_id UUID NOT NULL,
    identity_revision BIGINT NOT NULL,
    credential_revision BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_human_session_status CHECK (status IN ('ACTIVE','REVOKED')),
    CONSTRAINT ck_fw_auth_human_session_revisions CHECK (identity_revision > 0 AND credential_revision > 0)
);
CREATE INDEX ix_fw_auth_human_session_identity_status
    ON fw_auth_human_session(human_identity_node_id, status, expires_at);
CREATE INDEX ix_fw_auth_human_session_credential
    ON fw_auth_human_session(human_credential_id, status);
