CREATE TABLE fw_auth_oauth_code_exchange_audit_event (
    id UUID PRIMARY KEY,
    authorization_code_id UUID REFERENCES fw_auth_oauth_authorization_code(id),
    grant_id UUID REFERENCES fw_auth_oauth_grant(id),
    client_id VARCHAR(96),
    outcome VARCHAR(16) NOT NULL,
    reason_code VARCHAR(64) NOT NULL,
    correlation_id UUID,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_oauth_code_exchange_audit_outcome
      CHECK (outcome IN ('SUCCEEDED','REJECTED','REPLAYED')),
    CONSTRAINT ck_fw_auth_oauth_code_exchange_audit_reason
      CHECK (length(reason_code) BETWEEN 1 AND 64),
    CONSTRAINT ck_fw_auth_oauth_code_exchange_audit_code_grant
      CHECK ((authorization_code_id IS NULL) = (grant_id IS NULL)),
    CONSTRAINT ck_fw_auth_oauth_code_exchange_audit_success
      CHECK (
        outcome <> 'SUCCEEDED'
        OR (authorization_code_id IS NOT NULL AND grant_id IS NOT NULL
            AND reason_code = 'CODE_EXCHANGED')
      ),
    CONSTRAINT ck_fw_auth_oauth_code_exchange_audit_replay
      CHECK (outcome <> 'REPLAYED' OR reason_code = 'CODE_REPLAYED')
);

CREATE INDEX ix_fw_auth_oauth_code_exchange_audit_code_time
    ON fw_auth_oauth_code_exchange_audit_event(authorization_code_id, occurred_at DESC)
    WHERE authorization_code_id IS NOT NULL;
CREATE INDEX ix_fw_auth_oauth_code_exchange_audit_grant_time
    ON fw_auth_oauth_code_exchange_audit_event(grant_id, occurred_at DESC)
    WHERE grant_id IS NOT NULL;
CREATE INDEX ix_fw_auth_oauth_code_exchange_audit_client_time
    ON fw_auth_oauth_code_exchange_audit_event(client_id, occurred_at DESC)
    WHERE client_id IS NOT NULL;
