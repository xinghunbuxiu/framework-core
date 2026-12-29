-- Secret Center: opaque handle catalog + managed ciphertext. Plaintext never stored in fw_secret_ref.

CREATE TABLE fw_secret_ref (
    ref_id VARCHAR(200) NOT NULL,
    ref_kind VARCHAR(16) NOT NULL,
    usage_type VARCHAR(32) NOT NULL,
    provider VARCHAR(32) NOT NULL DEFAULT 'MANAGED',
    provider_ref VARCHAR(500),
    owner_app_code VARCHAR(200),
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    remark VARCHAR(1000),
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_secret_ref PRIMARY KEY (ref_id),
    CONSTRAINT ck_fw_secret_ref_kind CHECK (ref_kind IN ('SECRET', 'CERTIFICATE')),
    CONSTRAINT ck_fw_secret_ref_usage CHECK (usage_type IN (
        'INTEGRATION', 'WEBHOOK', 'JWT', 'PAYMENT', 'DEVICE', 'OTHER')),
    CONSTRAINT ck_fw_secret_ref_provider CHECK (provider IN ('MANAGED', 'ENV')),
    CONSTRAINT ck_fw_secret_ref_status CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_secret_ref_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_secret_ref_usage ON fw_secret_ref (usage_type, status);
CREATE INDEX ix_fw_secret_ref_owner ON fw_secret_ref (owner_app_code, status);

CREATE TABLE fw_secret_material (
    ref_id VARCHAR(200) NOT NULL,
    cipher_b64 TEXT NOT NULL,
    nonce_b64 VARCHAR(64) NOT NULL,
    key_version VARCHAR(32) NOT NULL DEFAULT 'v1',
    content_sha256 VARCHAR(64) NOT NULL,
    byte_length INT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_secret_material PRIMARY KEY (ref_id),
    CONSTRAINT fk_fw_secret_material_ref
        FOREIGN KEY (ref_id) REFERENCES fw_secret_ref (ref_id) ON DELETE CASCADE,
    CONSTRAINT ck_fw_secret_material_byte_length CHECK (byte_length > 0)
);

CREATE INDEX ix_fw_secret_material_updated ON fw_secret_material (updated_at DESC);
