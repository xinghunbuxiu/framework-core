-- Payment-owned STORE USES ACCOUNT bindings (ADR-0037).
-- Opaque unit/account IDs — not fw_node_relation until per-unit Nodes exist.

CREATE TABLE fw_plugin_payment_account_use (
    store_unit_id VARCHAR(128) NOT NULL,
    account_id VARCHAR(128) NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_payment_account_use PRIMARY KEY (store_unit_id, account_id),
    CONSTRAINT ck_fw_plugin_payment_account_use_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_payment_account_use_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_payment_account_use_store
    ON fw_plugin_payment_account_use (store_unit_id, status);
