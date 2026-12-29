-- Plugin-owned device registry for io.framework.device (ADR-0101).

CREATE TABLE fw_plugin_device (
    device_id VARCHAR(128) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    device_kind VARCHAR(32) NOT NULL,
    external_ref VARCHAR(128),
    credential_secret_ref VARCHAR(256),
    owner_app_code VARCHAR(200) NOT NULL,
    framework_node_id VARCHAR(64),
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_device PRIMARY KEY (device_id),
    CONSTRAINT ck_fw_plugin_device_kind
        CHECK (device_kind IN ('TERMINAL', 'PRINTER', 'SCANNER', 'GATEWAY', 'OTHER')),
    CONSTRAINT ck_fw_plugin_device_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_device_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_device_active
    ON fw_plugin_device (device_kind, status)
    WHERE status = 'ACTIVE';

CREATE UNIQUE INDEX ux_fw_plugin_device_framework_node
    ON fw_plugin_device (framework_node_id)
    WHERE framework_node_id IS NOT NULL;

CREATE TABLE fw_plugin_device_use (
    scope_ref VARCHAR(128) NOT NULL,
    device_id VARCHAR(128) NOT NULL,
    source_node_id VARCHAR(64),
    target_node_id VARCHAR(64),
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_device_use PRIMARY KEY (scope_ref, device_id),
    CONSTRAINT ck_fw_plugin_device_use_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_device_use_revision CHECK (revision > 0),
    CONSTRAINT fk_fw_plugin_device_use_device
        FOREIGN KEY (device_id) REFERENCES fw_plugin_device (device_id)
);

CREATE INDEX ix_fw_plugin_device_use_scope
    ON fw_plugin_device_use (scope_ref, status);
