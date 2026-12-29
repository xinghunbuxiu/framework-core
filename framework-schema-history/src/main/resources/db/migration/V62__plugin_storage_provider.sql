-- Storage PROVIDER catalog + object.provider_id (ADR-0041).

CREATE TABLE fw_plugin_storage_provider (
    provider_id VARCHAR(128) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    provider_type VARCHAR(32) NOT NULL,
    endpoint VARCHAR(500),
    region VARCHAR(128),
    bucket_name VARCHAR(200),
    prefix VARCHAR(200),
    domain VARCHAR(500),
    credential_secret_ref VARCHAR(200),
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_storage_provider PRIMARY KEY (provider_id),
    CONSTRAINT ck_fw_plugin_storage_provider_type
        CHECK (provider_type IN ('LOCAL', 'S3')),
    CONSTRAINT ck_fw_plugin_storage_provider_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_storage_provider_revision CHECK (revision > 0)
);

CREATE UNIQUE INDEX ux_fw_plugin_storage_provider_default
    ON fw_plugin_storage_provider (is_default)
    WHERE is_default = TRUE AND status = 'ACTIVE';

CREATE INDEX ix_fw_plugin_storage_provider_status
    ON fw_plugin_storage_provider (status, provider_type);

INSERT INTO fw_plugin_storage_provider (
    provider_id, display_name, provider_type, is_default, status, revision
) VALUES (
    'storage.local.default', 'Local blob store', 'LOCAL', TRUE, 'ACTIVE', 1
);

ALTER TABLE fw_plugin_storage_object
    ADD COLUMN IF NOT EXISTS provider_id VARCHAR(128);

UPDATE fw_plugin_storage_object
SET provider_id = 'storage.local.default'
WHERE provider_id IS NULL;

ALTER TABLE fw_plugin_storage_object
    ALTER COLUMN provider_id SET NOT NULL;

CREATE INDEX ix_fw_plugin_storage_object_provider
    ON fw_plugin_storage_object (provider_id, status);
