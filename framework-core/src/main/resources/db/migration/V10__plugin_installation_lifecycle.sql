CREATE TABLE fw_plugin_installation (
    plugin_id VARCHAR(200) PRIMARY KEY,
    plugin_version VARCHAR(64) NOT NULL,
    artifact_sha256 CHAR(64) NOT NULL,
    artifact_key VARCHAR(160) NOT NULL,
    status VARCHAR(24) NOT NULL,
    failure_code VARCHAR(80),
    revision BIGINT NOT NULL DEFAULT 1,
    installed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_plugin_installation_sha256
        CHECK (artifact_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_fw_plugin_installation_status
        CHECK (status IN ('STAGED','PROVISIONED','STARTED','ACTIVE','DISABLED','UNINSTALLING','FAILED')),
    CONSTRAINT ck_fw_plugin_installation_revision CHECK (revision > 0),
    CONSTRAINT ck_fw_plugin_installation_failure
        CHECK ((status = 'FAILED' AND failure_code IS NOT NULL)
            OR (status <> 'FAILED' AND failure_code IS NULL))
);

CREATE INDEX ix_fw_plugin_installation_status
    ON fw_plugin_installation(status, plugin_id);
