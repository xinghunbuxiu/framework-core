-- Password changes are self-service HUMAN operations and revoke every active session.
-- Extend the append-only lifecycle audit to record the authenticated HUMAN actor.
ALTER TABLE fw_auth_human_credential_audit_event
    DROP CONSTRAINT ck_fw_auth_human_credential_audit_actor,
    DROP CONSTRAINT ck_fw_auth_human_credential_audit_operation;

ALTER TABLE fw_auth_human_credential_audit_event
    ADD CONSTRAINT ck_fw_auth_human_credential_audit_actor
    CHECK (
        (actor_type = 'SYSTEM'
            AND actor_node_id IS NULL
            AND actor_system_code IN ('HUMAN_IDENTITY_PROVISIONING','HUMAN_AUTHENTICATION_POLICY'))
        OR
        (actor_type = 'HUMAN'
            AND actor_node_id = human_node_id
            AND actor_system_code IS NULL)
    ),
    ADD CONSTRAINT ck_fw_auth_human_credential_audit_operation
    CHECK (
        (operation = 'CREATE'
            AND actor_type = 'SYSTEM'
            AND actor_system_code = 'HUMAN_IDENTITY_PROVISIONING'
            AND before_status IS NULL AND after_status = 'ACTIVE'
            AND before_failed_attempts IS NULL AND after_failed_attempts = 0
            AND before_locked_until IS NULL AND after_locked_until IS NULL
            AND reason_code = 'IDENTITY_PROVISIONED')
        OR
        (operation = 'LOCK'
            AND actor_type = 'SYSTEM'
            AND actor_system_code = 'HUMAN_AUTHENTICATION_POLICY'
            AND before_status = 'ACTIVE' AND after_status = 'ACTIVE'
            AND before_failed_attempts IS NOT NULL AND after_failed_attempts >= 10
            AND (before_locked_until IS NULL OR before_locked_until <= occurred_at)
            AND after_locked_until > occurred_at
            AND reason_code = 'FAILED_ATTEMPTS_THRESHOLD_REACHED')
        OR
        (operation = 'UNLOCK'
            AND actor_type = 'SYSTEM'
            AND actor_system_code = 'HUMAN_AUTHENTICATION_POLICY'
            AND before_status = 'ACTIVE' AND after_status = 'ACTIVE'
            AND before_failed_attempts >= 10 AND after_failed_attempts = 0
            AND before_locked_until IS NOT NULL AND before_locked_until <= occurred_at
            AND after_locked_until IS NULL
            AND reason_code = 'SUCCESSFUL_AUTHENTICATION_AFTER_LOCK_EXPIRY')
        OR
        (operation = 'CHANGE_PASSWORD'
            AND actor_type = 'HUMAN'
            AND actor_node_id = human_node_id
            AND actor_system_code IS NULL
            AND before_status = 'ACTIVE' AND after_status = 'ACTIVE'
            AND before_failed_attempts IS NOT NULL AND after_failed_attempts = 0
            AND (before_locked_until IS NULL OR before_locked_until <= occurred_at)
            AND after_locked_until IS NULL
            AND reason_code = 'PASSWORD_CHANGED')
    );

-- Session and refresh-token teardown is attributed to the HUMAN credential lifecycle.
ALTER TABLE fw_auth_human_session_audit_event
    DROP CONSTRAINT ck_fw_auth_human_session_audit_actor,
    DROP CONSTRAINT ck_fw_auth_human_session_audit_operation;

ALTER TABLE fw_auth_human_session_audit_event
    ADD CONSTRAINT ck_fw_auth_human_session_audit_actor
    CHECK (
        (actor_type = 'HUMAN' AND actor_node_id IS NOT NULL
            AND actor_node_id = human_node_id AND actor_system_code IS NULL)
        OR
        (actor_type = 'SYSTEM' AND actor_node_id IS NULL
            AND actor_system_code IN ('HUMAN_REFRESH_SECURITY','HUMAN_CREDENTIAL_LIFECYCLE'))
    ),
    ADD CONSTRAINT ck_fw_auth_human_session_audit_operation
    CHECK (
        (operation = 'CREATE' AND actor_type = 'HUMAN'
            AND before_status IS NULL AND after_status = 'ACTIVE'
            AND reason_code = 'LOGIN_SUCCEEDED')
        OR
        (operation = 'REVOKE' AND actor_type = 'HUMAN'
            AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
            AND reason_code IN ('USER_LOGOUT','SESSION_REPLACED'))
        OR
        (operation = 'REVOKE' AND actor_type = 'SYSTEM'
            AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
            AND (
                (actor_system_code = 'HUMAN_REFRESH_SECURITY'
                    AND reason_code IN ('REFRESH_REUSE_DETECTED','REFRESH_ROTATION_CONFLICT'))
                OR
                (actor_system_code = 'HUMAN_CREDENTIAL_LIFECYCLE'
                    AND reason_code = 'PASSWORD_CHANGED')
            ))
    );

ALTER TABLE fw_auth_human_refresh_token_audit_event
    DROP CONSTRAINT ck_fw_auth_human_refresh_token_audit_actor,
    DROP CONSTRAINT ck_fw_auth_human_refresh_token_audit_operation;

ALTER TABLE fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT ck_fw_auth_human_refresh_token_audit_actor
    CHECK (
        (actor_type = 'HUMAN' AND actor_node_id IS NOT NULL
            AND actor_node_id = human_node_id AND actor_system_code IS NULL)
        OR
        (actor_type = 'SYSTEM' AND actor_node_id IS NULL
            AND actor_system_code IN ('HUMAN_REFRESH_SECURITY','HUMAN_CREDENTIAL_LIFECYCLE'))
    ),
    ADD CONSTRAINT ck_fw_auth_human_refresh_token_audit_operation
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
            AND (
                (actor_system_code = 'HUMAN_REFRESH_SECURITY'
                    AND reason_code IN ('REFRESH_REUSE_DETECTED','REFRESH_ROTATION_CONFLICT'))
                OR
                (actor_system_code = 'HUMAN_CREDENTIAL_LIFECYCLE'
                    AND reason_code = 'PASSWORD_CHANGED')
            ))
    );
