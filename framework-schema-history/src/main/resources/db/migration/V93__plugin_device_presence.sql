-- Device heartbeat / presence (ADR-0102).

ALTER TABLE fw_plugin_device
    ADD COLUMN last_seen_at TIMESTAMPTZ,
    ADD COLUMN presence VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN';

ALTER TABLE fw_plugin_device
    ADD CONSTRAINT ck_fw_plugin_device_presence
        CHECK (presence IN ('UNKNOWN', 'ONLINE', 'OFFLINE'));

CREATE INDEX ix_fw_plugin_device_presence
    ON fw_plugin_device (presence, last_seen_at)
    WHERE status = 'ACTIVE';
