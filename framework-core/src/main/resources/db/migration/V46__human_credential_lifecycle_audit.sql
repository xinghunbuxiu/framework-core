CREATE TABLE fw_auth_human_credential_audit_event (
    id UUID PRIMARY KEY,
    credential_id UUID NOT NULL REFERENCES fw_auth_human_credential(id),
    human_node_id UUID NOT NULL REFERENCES fw_node(id),
    actor_type VARCHAR(16) NOT NULL,
    actor_node_id UUID REFERENCES fw_node(id),
    actor_system_code VARCHAR(64),
    operation VARCHAR(16) NOT NULL,
    before_status VARCHAR(24),
    after_status VARCHAR(24) NOT NULL,
    before_failed_attempts INTEGER,
    after_failed_attempts INTEGER NOT NULL,
    before_locked_until TIMESTAMPTZ,
    after_locked_until TIMESTAMPTZ,
    reason_code VARCHAR(64) NOT NULL,
    correlation_id UUID,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_human_credential_audit_actor
      CHECK (
        actor_type = 'SYSTEM'
        AND actor_node_id IS NULL
        AND actor_system_code IN ('HUMAN_IDENTITY_PROVISIONING','HUMAN_AUTHENTICATION_POLICY')
      ),
    CONSTRAINT ck_fw_auth_human_credential_audit_operation
      CHECK (
        (operation = 'CREATE'
          AND actor_system_code = 'HUMAN_IDENTITY_PROVISIONING'
          AND before_status IS NULL AND after_status = 'ACTIVE'
          AND before_failed_attempts IS NULL AND after_failed_attempts = 0
          AND before_locked_until IS NULL AND after_locked_until IS NULL
          AND reason_code = 'IDENTITY_PROVISIONED')
        OR
        (operation = 'LOCK'
          AND actor_system_code = 'HUMAN_AUTHENTICATION_POLICY'
          AND before_status = 'ACTIVE' AND after_status = 'ACTIVE'
          AND before_failed_attempts IS NOT NULL AND after_failed_attempts >= 10
          AND (before_locked_until IS NULL OR before_locked_until <= occurred_at)
          AND after_locked_until > occurred_at
          AND reason_code = 'FAILED_ATTEMPTS_THRESHOLD_REACHED')
        OR
        (operation = 'UNLOCK'
          AND actor_system_code = 'HUMAN_AUTHENTICATION_POLICY'
          AND before_status = 'ACTIVE' AND after_status = 'ACTIVE'
          AND before_failed_attempts >= 10 AND after_failed_attempts = 0
          AND before_locked_until IS NOT NULL AND before_locked_until <= occurred_at
          AND after_locked_until IS NULL
          AND reason_code = 'SUCCESSFUL_AUTHENTICATION_AFTER_LOCK_EXPIRY')
      )
);

CREATE INDEX ix_fw_auth_human_credential_audit_credential_time
    ON fw_auth_human_credential_audit_event(credential_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_human_credential_audit_human_time
    ON fw_auth_human_credential_audit_event(human_node_id, occurred_at DESC);
