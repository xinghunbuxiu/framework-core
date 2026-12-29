-- Plugin-owned event subscriptions + delivery ledger for io.framework.event (ADR-0042).
-- Exact type match + opaque consumer_ref; process-local fan-out evidence only.

CREATE TABLE fw_plugin_event_subscription (
    subscription_id VARCHAR(128) NOT NULL,
    event_type_id VARCHAR(200) NOT NULL,
    consumer_ref VARCHAR(200) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_event_subscription PRIMARY KEY (subscription_id),
    CONSTRAINT ck_fw_plugin_event_subscription_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_event_subscription_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_event_subscription_active_type
    ON fw_plugin_event_subscription (event_type_id)
    WHERE status = 'ACTIVE';

CREATE TABLE fw_plugin_event_delivery (
    delivery_id VARCHAR(64) NOT NULL,
    event_id VARCHAR(64) NOT NULL,
    subscription_id VARCHAR(128) NOT NULL,
    consumer_ref VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_event_delivery PRIMARY KEY (delivery_id),
    CONSTRAINT ux_fw_plugin_event_delivery_event_sub UNIQUE (event_id, subscription_id),
    CONSTRAINT ck_fw_plugin_event_delivery_status
        CHECK (status IN ('DELIVERED', 'FAILED')),
    CONSTRAINT ck_fw_plugin_event_delivery_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_event_delivery_event
    ON fw_plugin_event_delivery (event_id);
