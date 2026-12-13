CREATE TABLE fw_auth_oauth_pending_authorization (
    id UUID PRIMARY KEY,
    client_id VARCHAR(96) NOT NULL REFERENCES fw_auth_oauth_client(client_id),
    human_node_id UUID NOT NULL,
    human_session_id UUID NOT NULL,
    redirect_uri VARCHAR(2048) NOT NULL,
    resource_uri VARCHAR(2048) NOT NULL,
    scopes JSONB NOT NULL,
    code_challenge VARCHAR(128) NOT NULL,
    code_challenge_method VARCHAR(8) NOT NULL,
    state_value VARCHAR(512) NOT NULL,
    csrf_token_hash CHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    decided_at TIMESTAMPTZ,
    CONSTRAINT ck_fw_auth_oauth_pending_status
      CHECK (status IN ('PENDING','APPROVED','DENIED','EXPIRED')),
    CONSTRAINT ck_fw_auth_oauth_pending_scopes
      CHECK (jsonb_typeof(scopes)='array'),
    CONSTRAINT ck_fw_auth_oauth_pending_pkce
      CHECK (code_challenge_method='S256'),
    CONSTRAINT ck_fw_auth_oauth_pending_expiry
      CHECK (expires_at > created_at),
    CONSTRAINT ck_fw_auth_oauth_pending_decision
      CHECK ((status='PENDING') = (decided_at IS NULL))
);

CREATE INDEX ix_fw_auth_oauth_pending_session
    ON fw_auth_oauth_pending_authorization(human_session_id, status, expires_at);
CREATE INDEX ix_fw_auth_oauth_pending_client
    ON fw_auth_oauth_pending_authorization(client_id, created_at DESC);
