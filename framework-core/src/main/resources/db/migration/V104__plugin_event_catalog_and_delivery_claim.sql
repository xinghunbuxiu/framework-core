-- Event type catalog + claim-before-invoke delivery (ADR-0122).
-- Kafka/Redpanda remains producer-only; this slice does not add consumer groups.

CREATE TABLE fw_plugin_event_type (
    event_type_id VARCHAR(200) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    schema_version INTEGER NOT NULL DEFAULT 1,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    retention_days INTEGER,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_event_type PRIMARY KEY (event_type_id),
    CONSTRAINT ck_fw_plugin_event_type_status CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_event_type_schema_version CHECK (schema_version >= 1),
    CONSTRAINT ck_fw_plugin_event_type_retention
        CHECK (retention_days IS NULL OR retention_days > 0)
);

INSERT INTO fw_plugin_event_type (event_type_id, display_name, schema_version, status)
VALUES ('framework.ping', 'Framework ping', 1, 'ACTIVE');

ALTER TABLE fw_plugin_event_outbox
    ADD COLUMN schema_version INTEGER NOT NULL DEFAULT 1,
    ADD COLUMN producer_ref VARCHAR(200),
    ADD COLUMN occurred_at TIMESTAMPTZ,
    ADD COLUMN correlation_id VARCHAR(128),
    ADD COLUMN attempt_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN last_error VARCHAR(1000);

ALTER TABLE fw_plugin_event_outbox
    ADD CONSTRAINT ck_fw_plugin_event_outbox_schema_version CHECK (schema_version >= 1),
    ADD CONSTRAINT ck_fw_plugin_event_outbox_attempt CHECK (attempt_count >= 0);

DROP INDEX IF EXISTS ix_fw_plugin_event_outbox_pending;
CREATE INDEX ix_fw_plugin_event_outbox_pending
    ON fw_plugin_event_outbox (next_attempt_at, created_at)
    WHERE status = 'PENDING';

ALTER TABLE fw_plugin_event_delivery
    DROP CONSTRAINT ck_fw_plugin_event_delivery_status;
ALTER TABLE fw_plugin_event_delivery
    ADD CONSTRAINT ck_fw_plugin_event_delivery_status
        CHECK (status IN ('CLAIMED', 'DELIVERED', 'FAILED'));
ALTER TABLE fw_plugin_event_delivery
    ADD COLUMN attempt_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN last_error VARCHAR(1000);
ALTER TABLE fw_plugin_event_delivery
    ADD CONSTRAINT ck_fw_plugin_event_delivery_attempt CHECK (attempt_count >= 0);
