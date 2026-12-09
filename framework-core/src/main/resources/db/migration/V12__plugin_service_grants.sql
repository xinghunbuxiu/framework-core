CREATE TABLE fw_plugin_service_grant (
    plugin_id VARCHAR(200) NOT NULL,
    service_id VARCHAR(200) NOT NULL,
    contract_version VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    granted_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (plugin_id, service_id),
    CONSTRAINT ck_fw_plugin_service_grant_status
        CHECK (status IN ('GRANTED', 'REVOKED')),
    CONSTRAINT ck_fw_plugin_service_grant_revision CHECK (revision > 0),
    CONSTRAINT ck_fw_plugin_service_grant_timestamps
        CHECK ((status = 'GRANTED' AND granted_at IS NOT NULL AND revoked_at IS NULL)
            OR (status = 'REVOKED' AND granted_at IS NOT NULL AND revoked_at IS NOT NULL)),
    CONSTRAINT ck_fw_plugin_service_grant_service_id
        CHECK (service_id ~ '^[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+$')
);

CREATE INDEX ix_fw_plugin_service_grant_status
    ON fw_plugin_service_grant(plugin_id, status, service_id);
