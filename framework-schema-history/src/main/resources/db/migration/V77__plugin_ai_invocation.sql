-- AI durable invoke-accept ledger (ADR-0056). No inference engine in this slice.

CREATE TABLE fw_plugin_ai_invocation (
    invocation_id VARCHAR(64) NOT NULL,
    model_id VARCHAR(128) NOT NULL,
    input_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_ai_invocation PRIMARY KEY (invocation_id),
    CONSTRAINT fk_fw_plugin_ai_invocation_model
        FOREIGN KEY (model_id) REFERENCES fw_plugin_ai_model (model_id),
    CONSTRAINT ck_fw_plugin_ai_invocation_status
        CHECK (status IN ('ACCEPTED', 'FAILED')),
    CONSTRAINT ck_fw_plugin_ai_invocation_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_ai_invocation_model
    ON fw_plugin_ai_invocation (model_id, created_at);
