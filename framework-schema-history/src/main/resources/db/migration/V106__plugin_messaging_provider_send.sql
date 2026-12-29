-- Messaging real Provider send + inbox/receipts (ADR-0132).
-- Replaces ACCEPTED→DELIVERED noop with SENDING claim + provider outcomes.

ALTER TABLE fw_plugin_messaging_message
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_messaging_message_status;

ALTER TABLE fw_plugin_messaging_message
    ADD COLUMN IF NOT EXISTS provider_ref VARCHAR(64),
    ADD COLUMN IF NOT EXISTS provider_message_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS last_error VARCHAR(1000),
    ADD COLUMN IF NOT EXISTS locked_until TIMESTAMPTZ;

ALTER TABLE fw_plugin_messaging_message
    ADD CONSTRAINT ck_fw_plugin_messaging_message_status
        CHECK (status IN ('ACCEPTED', 'SENDING', 'SENT', 'DELIVERED', 'FAILED', 'UNKNOWN'));

DROP INDEX IF EXISTS ix_fw_plugin_messaging_message_accepted;
CREATE INDEX ix_fw_plugin_messaging_message_accepted
    ON fw_plugin_messaging_message (status, created_at)
    WHERE status = 'ACCEPTED';

CREATE TABLE fw_plugin_messaging_inbox (
    inbox_id VARCHAR(64) NOT NULL,
    message_id VARCHAR(64) NOT NULL,
    recipient_ref VARCHAR(200) NOT NULL,
    subject VARCHAR(500),
    body_json JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_messaging_inbox PRIMARY KEY (inbox_id),
    CONSTRAINT uq_fw_plugin_messaging_inbox_message UNIQUE (message_id),
    CONSTRAINT fk_fw_plugin_messaging_inbox_message
        FOREIGN KEY (message_id) REFERENCES fw_plugin_messaging_message (message_id)
);

CREATE INDEX ix_fw_plugin_messaging_inbox_recipient
    ON fw_plugin_messaging_inbox (recipient_ref, created_at DESC);

CREATE TABLE fw_plugin_messaging_receipt (
    receipt_id VARCHAR(64) NOT NULL,
    message_id VARCHAR(64) NOT NULL,
    provider_ref VARCHAR(64) NOT NULL,
    outcome VARCHAR(16) NOT NULL,
    provider_message_id VARCHAR(128),
    raw_payload_json JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_messaging_receipt PRIMARY KEY (receipt_id),
    CONSTRAINT uq_fw_plugin_messaging_receipt_idempotent
        UNIQUE (message_id, provider_ref, outcome),
    CONSTRAINT fk_fw_plugin_messaging_receipt_message
        FOREIGN KEY (message_id) REFERENCES fw_plugin_messaging_message (message_id),
    CONSTRAINT ck_fw_plugin_messaging_receipt_outcome
        CHECK (outcome IN ('SENT', 'DELIVERED', 'FAILED', 'UNKNOWN', 'BOUNCED'))
);

CREATE INDEX ix_fw_plugin_messaging_receipt_message
    ON fw_plugin_messaging_receipt (message_id, created_at DESC);
