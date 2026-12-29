CREATE TABLE fw_auth_human_credential (
    id UUID PRIMARY KEY,
    human_identity_node_id UUID NOT NULL,
    credential_type VARCHAR(24) NOT NULL,
    identifier VARCHAR(254) NOT NULL,
    normalized_identifier VARCHAR(254) NOT NULL,
    password_hash VARCHAR(512) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    revision BIGINT NOT NULL DEFAULT 1,
    failed_attempts INTEGER NOT NULL DEFAULT 0,
    locked_until TIMESTAMPTZ,
    last_authenticated_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_human_credential_type CHECK (credential_type IN ('PASSWORD')),
    CONSTRAINT ck_fw_auth_human_credential_status CHECK (status IN ('ACTIVE','SUSPENDED','REVOKED')),
    CONSTRAINT ck_fw_auth_human_credential_revision CHECK (revision > 0),
    CONSTRAINT ck_fw_auth_human_credential_failed_attempts CHECK (failed_attempts >= 0)
);

CREATE UNIQUE INDEX uq_fw_auth_human_credential_identifier
    ON fw_auth_human_credential(credential_type, normalized_identifier);
CREATE INDEX ix_fw_auth_human_credential_identity_status
    ON fw_auth_human_credential(human_identity_node_id, status);
