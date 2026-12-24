-- ADR-0166: Device deviceId/commandId + Messaging channel/message/inbox/receipt per App.

-- ---------------------------------------------------------------------------
-- DEVICE
-- ---------------------------------------------------------------------------
UPDATE fw_plugin_device
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_device
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_device_use
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_device_use_device;
ALTER TABLE fw_plugin_device_command
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_device_command_device;

ALTER TABLE fw_plugin_device
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_device;

ALTER TABLE fw_plugin_device
    ADD CONSTRAINT pk_fw_plugin_device
        PRIMARY KEY (owner_app_code, device_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_device_id
    ON fw_plugin_device (device_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_device_owner_active
    ON fw_plugin_device (owner_app_code, status);

ALTER TABLE fw_plugin_device_command
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_device_command c
SET owner_app_code = d.owner_app_code
FROM fw_plugin_device d
WHERE c.device_id = d.device_id
  AND (c.owner_app_code IS NULL OR btrim(c.owner_app_code) = '');

UPDATE fw_plugin_device_command
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_device_command
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_device_command
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_device_command;

ALTER TABLE fw_plugin_device_command
    ADD CONSTRAINT pk_fw_plugin_device_command
        PRIMARY KEY (owner_app_code, command_id);

ALTER TABLE fw_plugin_device_command
    ADD CONSTRAINT fk_fw_plugin_device_command_device
        FOREIGN KEY (owner_app_code, device_id)
        REFERENCES fw_plugin_device (owner_app_code, device_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_device_command_owner_accepted
    ON fw_plugin_device_command (owner_app_code, status, created_at)
    WHERE status = 'ACCEPTED';

ALTER TABLE fw_plugin_device_use
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_device_use u
SET owner_app_code = d.owner_app_code
FROM fw_plugin_device d
WHERE u.device_id = d.device_id
  AND (u.owner_app_code IS NULL OR btrim(u.owner_app_code) = '');

UPDATE fw_plugin_device_use
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_device_use
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_device_use
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_device_use;

ALTER TABLE fw_plugin_device_use
    ADD CONSTRAINT pk_fw_plugin_device_use
        PRIMARY KEY (owner_app_code, scope_ref, device_id);

ALTER TABLE fw_plugin_device_use
    ADD CONSTRAINT fk_fw_plugin_device_use_device
        FOREIGN KEY (owner_app_code, device_id)
        REFERENCES fw_plugin_device (owner_app_code, device_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_device_use_owner_scope
    ON fw_plugin_device_use (owner_app_code, scope_ref, status);

-- ---------------------------------------------------------------------------
-- MESSAGING CHANNEL
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_messaging_message
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_messaging_message_channel;
ALTER TABLE fw_plugin_messaging_inbox
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_messaging_inbox_message;
ALTER TABLE fw_plugin_messaging_receipt
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_messaging_receipt_message;

ALTER TABLE fw_plugin_messaging_channel
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_messaging_channel
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_messaging_channel
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_messaging_channel
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_messaging_channel;

ALTER TABLE fw_plugin_messaging_channel
    ADD CONSTRAINT pk_fw_plugin_messaging_channel
        PRIMARY KEY (owner_app_code, channel_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_messaging_channel_id
    ON fw_plugin_messaging_channel (channel_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_messaging_channel_owner_active
    ON fw_plugin_messaging_channel (owner_app_code, status);

-- ---------------------------------------------------------------------------
-- MESSAGING MESSAGE
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_messaging_message
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_messaging_message m
SET owner_app_code = c.owner_app_code
FROM fw_plugin_messaging_channel c
WHERE m.channel_id = c.channel_id
  AND (m.owner_app_code IS NULL OR btrim(m.owner_app_code) = '');

UPDATE fw_plugin_messaging_message
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_messaging_message
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_messaging_message
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_messaging_message;

ALTER TABLE fw_plugin_messaging_message
    ADD CONSTRAINT pk_fw_plugin_messaging_message
        PRIMARY KEY (owner_app_code, message_id);

ALTER TABLE fw_plugin_messaging_message
    ADD CONSTRAINT fk_fw_plugin_messaging_message_channel
        FOREIGN KEY (owner_app_code, channel_id)
        REFERENCES fw_plugin_messaging_channel (owner_app_code, channel_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_messaging_message_owner_accepted
    ON fw_plugin_messaging_message (owner_app_code, status, created_at)
    WHERE status = 'ACCEPTED';

-- ---------------------------------------------------------------------------
-- MESSAGING INBOX / RECEIPT
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_messaging_inbox
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_messaging_inbox i
SET owner_app_code = m.owner_app_code
FROM fw_plugin_messaging_message m
WHERE i.message_id = m.message_id
  AND (i.owner_app_code IS NULL OR btrim(i.owner_app_code) = '');

UPDATE fw_plugin_messaging_inbox
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_messaging_inbox
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_messaging_inbox
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_messaging_inbox;
ALTER TABLE fw_plugin_messaging_inbox
    DROP CONSTRAINT IF EXISTS uq_fw_plugin_messaging_inbox_message;

ALTER TABLE fw_plugin_messaging_inbox
    ADD CONSTRAINT pk_fw_plugin_messaging_inbox
        PRIMARY KEY (owner_app_code, inbox_id);

ALTER TABLE fw_plugin_messaging_inbox
    ADD CONSTRAINT uq_fw_plugin_messaging_inbox_message
        UNIQUE (owner_app_code, message_id);

ALTER TABLE fw_plugin_messaging_inbox
    ADD CONSTRAINT fk_fw_plugin_messaging_inbox_message
        FOREIGN KEY (owner_app_code, message_id)
        REFERENCES fw_plugin_messaging_message (owner_app_code, message_id);

ALTER TABLE fw_plugin_messaging_receipt
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_messaging_receipt r
SET owner_app_code = m.owner_app_code
FROM fw_plugin_messaging_message m
WHERE r.message_id = m.message_id
  AND (r.owner_app_code IS NULL OR btrim(r.owner_app_code) = '');

UPDATE fw_plugin_messaging_receipt
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_messaging_receipt
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_messaging_receipt
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_messaging_receipt;
ALTER TABLE fw_plugin_messaging_receipt
    DROP CONSTRAINT IF EXISTS uq_fw_plugin_messaging_receipt_idempotent;

ALTER TABLE fw_plugin_messaging_receipt
    ADD CONSTRAINT pk_fw_plugin_messaging_receipt
        PRIMARY KEY (owner_app_code, receipt_id);

ALTER TABLE fw_plugin_messaging_receipt
    ADD CONSTRAINT uq_fw_plugin_messaging_receipt_idempotent
        UNIQUE (owner_app_code, message_id, provider_ref, outcome);

ALTER TABLE fw_plugin_messaging_receipt
    ADD CONSTRAINT fk_fw_plugin_messaging_receipt_message
        FOREIGN KEY (owner_app_code, message_id)
        REFERENCES fw_plugin_messaging_message (owner_app_code, message_id);
