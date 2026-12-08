CREATE TABLE fw_auth_client_credential (
    id UUID PRIMARY KEY,
    client_id VARCHAR(80) NOT NULL UNIQUE,
    secret_hash CHAR(64) NOT NULL,
    instance_node_id UUID NOT NULL,
    identity_node_id UUID NOT NULL,
    app_node_id UUID NOT NULL,
    app_revision BIGINT NOT NULL,
    instance_revision BIGINT NOT NULL,
    identity_revision BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    revision BIGINT NOT NULL DEFAULT 1,
    expires_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_client_credential_status
      CHECK(status IN ('ACTIVE','SUSPENDED','REVOKED','EXPIRED')),
    CONSTRAINT ck_fw_auth_client_credential_revision CHECK(revision > 0),
    CONSTRAINT ck_fw_auth_client_credential_identity_distinct
      CHECK(instance_node_id <> identity_node_id),
    CONSTRAINT ck_fw_auth_client_credential_revoked_at
      CHECK((status = 'REVOKED') = (revoked_at IS NOT NULL))
);

CREATE UNIQUE INDEX uq_fw_auth_client_credential_active_instance
    ON fw_auth_client_credential(instance_node_id)
    WHERE status = 'ACTIVE';
CREATE INDEX ix_fw_auth_client_credential_identity_status
    ON fw_auth_client_credential(identity_node_id,status);
CREATE INDEX ix_fw_auth_client_credential_expiry
    ON fw_auth_client_credential(expires_at)
    WHERE status = 'ACTIVE' AND expires_at IS NOT NULL;
