-- Plugin-owned messaging channels for io.framework.messaging (ADR-0046).

CREATE TABLE fw_plugin_messaging_channel (
    channel_id VARCHAR(128) NOT NULL,
    channel_kind VARCHAR(16) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_messaging_channel PRIMARY KEY (channel_id),
    CONSTRAINT ck_fw_plugin_messaging_channel_kind
        CHECK (channel_kind IN ('EMAIL', 'SMS', 'IN_APP', 'PUSH')),
    CONSTRAINT ck_fw_plugin_messaging_channel_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_messaging_channel_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_messaging_channel_active
    ON fw_plugin_messaging_channel (status)
    WHERE status = 'ACTIVE';
