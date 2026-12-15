ALTER TABLE fw_auth_human_credential_audit_event
    DROP CONSTRAINT ck_fw_auth_human_credential_audit_operation;

ALTER TABLE fw_auth_human_credential_audit_event
    ADD CONSTRAINT ck_fw_auth_human_credential_audit_operation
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
        AND before_failed_attempts IS NOT NULL
        AND before_failed_attempts >= 0
        AND after_failed_attempts = before_failed_attempts + 1
        AND after_locked_until IS NOT NULL
        AND (before_locked_until IS NULL OR after_locked_until > before_locked_until)
        AND reason_code = 'FAILED_ATTEMPTS_THRESHOLD_REACHED')
      OR
      (operation = 'UNLOCK'
        AND actor_system_code = 'HUMAN_AUTHENTICATION_POLICY'
        AND before_status = 'ACTIVE' AND after_status = 'ACTIVE'
        AND before_failed_attempts > 0 AND after_failed_attempts = 0
        AND before_locked_until IS NOT NULL AND after_locked_until IS NULL
        AND reason_code = 'SUCCESSFUL_AUTHENTICATION_AFTER_LOCK_EXPIRY')
    );
