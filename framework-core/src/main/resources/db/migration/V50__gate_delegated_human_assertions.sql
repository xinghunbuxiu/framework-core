CREATE TABLE fw_auth_gate_delegated_human_assertion (
    id UUID PRIMARY KEY,
    jti VARCHAR(64) NOT NULL UNIQUE,
    assertion_hash CHAR(64) NOT NULL UNIQUE,
    audience_uri VARCHAR(2048) NOT NULL,
    service_client_id VARCHAR(96) NOT NULL,
    service_node_id UUID NOT NULL REFERENCES fw_node(id),
    oauth_access_token_id UUID NOT NULL REFERENCES fw_auth_oauth_access_token(id),
    grant_id UUID NOT NULL REFERENCES fw_auth_oauth_grant(id),
    oauth_client_id VARCHAR(96) NOT NULL REFERENCES fw_auth_oauth_client(client_id),
    human_node_id UUID NOT NULL REFERENCES fw_node(id),
    human_session_id UUID NOT NULL REFERENCES fw_auth_human_session(id),
    human_credential_id UUID NOT NULL REFERENCES fw_auth_human_credential(id),
    correlation_id UUID,
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_gate_delegated_assertion_expiry
      CHECK (expires_at > issued_at),
    CONSTRAINT ck_fw_auth_gate_delegated_assertion_ttl
      CHECK (expires_at <= issued_at + INTERVAL '60 seconds')
);

CREATE INDEX ix_fw_auth_gate_delegated_assertion_expiry
    ON fw_auth_gate_delegated_human_assertion(expires_at)
    WHERE consumed_at IS NULL;
CREATE INDEX ix_fw_auth_gate_delegated_assertion_service
    ON fw_auth_gate_delegated_human_assertion(service_client_id, service_node_id, issued_at DESC);
CREATE INDEX ix_fw_auth_gate_delegated_assertion_human
    ON fw_auth_gate_delegated_human_assertion(human_node_id, human_session_id, issued_at DESC);
CREATE INDEX ix_fw_auth_gate_delegated_assertion_oauth
    ON fw_auth_gate_delegated_human_assertion(oauth_access_token_id, grant_id);
