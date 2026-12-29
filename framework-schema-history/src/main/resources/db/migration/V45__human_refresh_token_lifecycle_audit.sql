CREATE TABLE fw_auth_human_refresh_token_audit_event (
    id UUID PRIMARY KEY,
    token_id UUID NOT NULL REFERENCES fw_auth_human_refresh_token(id),
    related_token_id UUID REFERENCES fw_auth_human_refresh_token(id),
    session_id UUID NOT NULL REFERENCES fw_auth_human_session(id),
    human_node_id UUID NOT NULL REFERENCES fw_node(id),
    actor_type VARCHAR(16) NOT NULL,
    actor_node_id UUID REFERENCES fw_node(id),
    actor_system_code VARCHAR(64),
    operation VARCHAR(16) NOT NULL,
    before_status VARCHAR(16),
    after_status VARCHAR(16) NOT NULL,
    reason_code VARCHAR(64) NOT NULL,
    correlation_id UUID,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_human_refresh_token_audit_actor
      CHECK (
        (actor_type = 'HUMAN' AND actor_node_id IS NOT NULL
          AND actor_node_id = human_node_id AND actor_system_code IS NULL)
        OR
        (actor_type = 'SYSTEM' AND actor_node_id IS NULL
          AND actor_system_code = 'HUMAN_REFRESH_SECURITY')
      ),
    CONSTRAINT ck_fw_auth_human_refresh_token_audit_operation
      CHECK (
        (operation = 'ISSUE' AND actor_type = 'HUMAN'
          AND related_token_id IS NULL
          AND before_status IS NULL AND after_status = 'ACTIVE'
          AND reason_code = 'SESSION_CREATED')
        OR
        (operation = 'ROTATE' AND actor_type = 'HUMAN'
          AND related_token_id IS NOT NULL
          AND before_status = 'ACTIVE' AND after_status = 'ROTATED'
          AND reason_code = 'REFRESH_TOKEN_ROTATED')
        OR
        (operation = 'REVOKE' AND actor_type = 'HUMAN'
          AND related_token_id IS NULL
          AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
          AND reason_code IN ('USER_LOGOUT','SESSION_REPLACED'))
        OR
        (operation = 'REVOKE' AND actor_type = 'SYSTEM'
          AND related_token_id IS NULL
          AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
          AND reason_code IN ('REFRESH_REUSE_DETECTED','REFRESH_ROTATION_CONFLICT'))
      )
);

CREATE UNIQUE INDEX uq_fw_auth_human_refresh_token_audit_token_operation
    ON fw_auth_human_refresh_token_audit_event(token_id, operation);
CREATE INDEX ix_fw_auth_human_refresh_token_audit_session_time
    ON fw_auth_human_refresh_token_audit_event(session_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_human_refresh_token_audit_human_time
    ON fw_auth_human_refresh_token_audit_event(human_node_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_human_refresh_token_audit_related_token
    ON fw_auth_human_refresh_token_audit_event(related_token_id)
    WHERE related_token_id IS NOT NULL;
