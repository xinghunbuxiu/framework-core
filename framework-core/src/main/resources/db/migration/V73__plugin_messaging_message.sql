-- Messaging durable send-accept ledger (ADR-0052). No provider delivery in this slice.

CREATE TABLE fw_plugin_messaging_message (
    message_id VARCHAR(64) NOT NULL,
    channel_id VARCHAR(128) NOT NULL,
    recipient_ref VARCHAR(200) NOT NULL,
    subject VARCHAR(500),
    body_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_messaging_message PRIMARY KEY (message_id),
    CONSTRAINT fk_fw_plugin_messaging_message_channel
        FOREIGN KEY (channel_id) REFERENCES fw_plugin_messaging_channel (channel_id),
    CONSTRAINT ck_fw_plugin_messaging_message_status
        CHECK (status IN ('ACCEPTED', 'FAILED')),
    CONSTRAINT ck_fw_plugin_messaging_message_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_messaging_message_channel
    ON fw_plugin_messaging_message (channel_id, created_at);
