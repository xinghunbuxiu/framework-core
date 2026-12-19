-- Plugin-owned object catalog for io.framework.storage (ADR-0039).

CREATE TABLE fw_plugin_storage_object (
    object_id VARCHAR(128) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    content_type VARCHAR(200) NOT NULL,
    size_bytes BIGINT NOT NULL,
    content_sha256 VARCHAR(64) NOT NULL,
    storage_key VARCHAR(200) NOT NULL,
    owner_app_code VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_storage_object PRIMARY KEY (object_id),
    CONSTRAINT ck_fw_plugin_storage_object_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_storage_object_revision CHECK (revision > 0),
    CONSTRAINT ck_fw_plugin_storage_object_size CHECK (size_bytes >= 0)
);

CREATE INDEX ix_fw_plugin_storage_object_owner
    ON fw_plugin_storage_object (owner_app_code, status);

CREATE INDEX ix_fw_plugin_storage_object_sha
    ON fw_plugin_storage_object (content_sha256);
