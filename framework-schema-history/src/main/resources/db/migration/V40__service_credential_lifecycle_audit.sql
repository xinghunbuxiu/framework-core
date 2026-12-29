CREATE TABLE fw_auth_service_credential_audit_event (
    id UUID PRIMARY KEY,
    credential_id UUID NOT NULL REFERENCES fw_auth_client_credential(id),
    related_credential_id UUID REFERENCES fw_auth_client_credential(id),
    actor_type VARCHAR(16) NOT NULL,
    actor_node_id UUID REFERENCES fw_node(id),
    actor_system_code VARCHAR(64),
    operation VARCHAR(24) NOT NULL,
    before_status VARCHAR(24),
    after_status VARCHAR(24) NOT NULL,
    reason_code VARCHAR(64) NOT NULL,
    app_node_id UUID NOT NULL REFERENCES fw_node(id),
    instance_node_id UUID NOT NULL REFERENCES fw_node(id),
    identity_node_id UUID NOT NULL REFERENCES fw_node(id),
    correlation_id UUID,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_service_credential_audit_actor
      CHECK (
        (actor_type = 'HUMAN' AND actor_node_id IS NOT NULL AND actor_system_code IS NULL)
        OR
        (actor_type = 'SYSTEM' AND actor_node_id IS NULL AND actor_system_code IS NOT NULL)
      ),
    CONSTRAINT ck_fw_auth_service_credential_audit_operation
      CHECK (operation IN ('CREATE','ROTATE','SUSPEND','RESUME','REVOKE','EXPIRE')),
    CONSTRAINT ck_fw_auth_service_credential_audit_before_status
      CHECK (before_status IS NULL OR before_status IN ('ACTIVE','SUSPENDED','REVOKED','EXPIRED')),
    CONSTRAINT ck_fw_auth_service_credential_audit_after_status
      CHECK (after_status IN ('ACTIVE','SUSPENDED','REVOKED','EXPIRED')),
    CONSTRAINT ck_fw_auth_service_credential_audit_reason
      CHECK (length(reason_code) BETWEEN 1 AND 64),
    CONSTRAINT ck_fw_auth_service_credential_audit_related
      CHECK ((operation = 'ROTATE') = (related_credential_id IS NOT NULL)),
    CONSTRAINT ck_fw_auth_service_credential_audit_transition
      CHECK (
        (operation = 'CREATE' AND before_status IS NULL AND after_status = 'ACTIVE')
        OR (operation = 'ROTATE' AND before_status = 'ACTIVE' AND after_status = 'REVOKED')
        OR (operation = 'SUSPEND' AND before_status = 'ACTIVE' AND after_status = 'SUSPENDED')
        OR (operation = 'RESUME' AND before_status = 'SUSPENDED' AND after_status = 'ACTIVE')
        OR (operation = 'REVOKE' AND before_status IN ('ACTIVE','SUSPENDED') AND after_status = 'REVOKED')
        OR (operation = 'EXPIRE' AND before_status = 'ACTIVE' AND after_status = 'EXPIRED')
      )
);

CREATE INDEX ix_fw_auth_service_credential_audit_credential_time
    ON fw_auth_service_credential_audit_event(credential_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_service_credential_audit_actor_time
    ON fw_auth_service_credential_audit_event(actor_node_id, occurred_at DESC)
    WHERE actor_node_id IS NOT NULL;
CREATE INDEX ix_fw_auth_service_credential_audit_time
    ON fw_auth_service_credential_audit_event(occurred_at DESC);
