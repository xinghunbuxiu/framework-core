-- Trusted Ed25519 publisher public keys for release-manifest.sig (ADR-0090 / PLUG-02).

CREATE TABLE fw_plugin_publisher_key (
    key_id VARCHAR(64) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    public_key_ed25519 VARCHAR(512) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT pk_fw_plugin_publisher_key PRIMARY KEY (key_id),
    CONSTRAINT uq_fw_plugin_publisher_key_material UNIQUE (public_key_ed25519),
    CONSTRAINT ck_fw_plugin_publisher_key_status
        CHECK (status IN ('ACTIVE', 'REVOKED')),
    CONSTRAINT ck_fw_plugin_publisher_key_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_publisher_key_active
    ON fw_plugin_publisher_key (status)
    WHERE status = 'ACTIVE';
