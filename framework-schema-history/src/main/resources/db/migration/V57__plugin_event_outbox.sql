-- Plugin-owned event outbox for io.framework.event (ADR-0035).
-- Durable publish evidence only — not a port of monolith event/delivery tables.

CREATE TABLE fw_plugin_event_outbox (
    event_id VARCHAR(64) NOT NULL,
    event_type_id VARCHAR(200) NOT NULL,
    payload_json JSONB NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_event_outbox PRIMARY KEY (event_id),
    CONSTRAINT ck_fw_plugin_event_outbox_status
        CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED')),
    CONSTRAINT ck_fw_plugin_event_outbox_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_event_outbox_pending
    ON fw_plugin_event_outbox (status, created_at)
    WHERE status = 'PENDING';
