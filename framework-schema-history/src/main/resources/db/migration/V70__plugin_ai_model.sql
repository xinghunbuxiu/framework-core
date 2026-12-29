-- Plugin-owned AI models for io.framework.ai (ADR-0050).

CREATE TABLE fw_plugin_ai_model (
    model_id VARCHAR(128) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    provider_ref VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_ai_model PRIMARY KEY (model_id),
    CONSTRAINT ck_fw_plugin_ai_model_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_ai_model_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_ai_model_active
    ON fw_plugin_ai_model (status)
    WHERE status = 'ACTIVE';
