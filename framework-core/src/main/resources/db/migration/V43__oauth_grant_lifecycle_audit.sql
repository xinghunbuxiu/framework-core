CREATE TABLE fw_auth_oauth_grant_audit_event (
    id UUID PRIMARY KEY,
    grant_id UUID NOT NULL REFERENCES fw_auth_oauth_grant(id),
    client_id VARCHAR(96) NOT NULL,
    human_node_id UUID NOT NULL REFERENCES fw_node(id),
    human_session_id UUID NOT NULL REFERENCES fw_auth_human_session(id),
    actor_type VARCHAR(16) NOT NULL,
    actor_node_id UUID REFERENCES fw_node(id),
    actor_system_code VARCHAR(64),
    operation VARCHAR(32) NOT NULL,
    before_status VARCHAR(16),
    after_status VARCHAR(16) NOT NULL,
    reason_code VARCHAR(64) NOT NULL,
    correlation_id UUID,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_oauth_grant_audit_actor
      CHECK (
        (actor_type = 'HUMAN' AND actor_node_id IS NOT NULL AND actor_system_code IS NULL)
        OR
        (actor_type = 'SYSTEM' AND actor_node_id IS NULL AND actor_system_code IS NOT NULL)
      ),
    CONSTRAINT ck_fw_auth_oauth_grant_audit_operation
      CHECK (
        (operation = 'CREATE' AND actor_type = 'HUMAN'
          AND before_status IS NULL AND after_status = 'ACTIVE'
          AND reason_code = 'HUMAN_CONSENT_APPROVED')
        OR
        (operation = 'REVOKE_SESSION' AND actor_type = 'SYSTEM'
          AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
          AND actor_system_code = 'HUMAN_SESSION_TEARDOWN'
          AND reason_code = 'HUMAN_SESSION_TEARDOWN')
        OR
        (operation = 'REVOKE_REFRESH_FAMILY' AND actor_type = 'SYSTEM'
          AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
          AND actor_system_code = 'OAUTH_REFRESH_SECURITY'
          AND reason_code IN ('REFRESH_REUSE_DETECTED','REFRESH_ROTATION_CONFLICT'))
      )
);

CREATE INDEX ix_fw_auth_oauth_grant_audit_grant_time
    ON fw_auth_oauth_grant_audit_event(grant_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_grant_audit_human_time
    ON fw_auth_oauth_grant_audit_event(human_node_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_grant_audit_session_time
    ON fw_auth_oauth_grant_audit_event(human_session_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_grant_audit_client_time
    ON fw_auth_oauth_grant_audit_event(client_id, occurred_at DESC);
