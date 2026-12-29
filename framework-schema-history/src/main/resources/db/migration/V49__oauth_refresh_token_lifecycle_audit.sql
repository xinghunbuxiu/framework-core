CREATE TABLE fw_auth_oauth_refresh_token_audit_event (
    id UUID PRIMARY KEY,
    refresh_token_id UUID NOT NULL REFERENCES fw_auth_oauth_refresh_token(id),
    previous_refresh_token_id UUID REFERENCES fw_auth_oauth_refresh_token(id),
    grant_id UUID NOT NULL REFERENCES fw_auth_oauth_grant(id),
    client_id VARCHAR(96) NOT NULL REFERENCES fw_auth_oauth_client(client_id),
    human_node_id UUID NOT NULL REFERENCES fw_node(id),
    human_session_id UUID NOT NULL REFERENCES fw_auth_human_session(id),
    operation VARCHAR(16) NOT NULL,
    reason_code VARCHAR(48) NOT NULL,
    correlation_id UUID,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_oauth_refresh_token_audit_operation
      CHECK (
        (operation = 'ISSUE' AND previous_refresh_token_id IS NULL
          AND reason_code = 'AUTHORIZATION_CODE_EXCHANGE')
        OR
        (operation = 'ROTATE' AND previous_refresh_token_id IS NOT NULL
          AND previous_refresh_token_id <> refresh_token_id
          AND reason_code = 'REFRESH_TOKEN_ROTATION')
      )
);

CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_grant_time
    ON fw_auth_oauth_refresh_token_audit_event(grant_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_client_time
    ON fw_auth_oauth_refresh_token_audit_event(client_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_human_time
    ON fw_auth_oauth_refresh_token_audit_event(human_node_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_session_time
    ON fw_auth_oauth_refresh_token_audit_event(human_session_id, occurred_at DESC);
