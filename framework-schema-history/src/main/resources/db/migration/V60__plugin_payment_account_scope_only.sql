-- ADR-0038: payment accounts hold payment material only; bindings use opaque scope_ref.

DROP INDEX IF EXISTS ix_fw_plugin_payment_account_resolve;
DROP INDEX IF EXISTS ix_fw_plugin_payment_account_merchant;

ALTER TABLE fw_plugin_payment_account
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_payment_account_type;

ALTER TABLE fw_plugin_payment_account
    DROP COLUMN IF EXISTS account_type,
    DROP COLUMN IF EXISTS merchant_unit_id,
    DROP COLUMN IF EXISTS store_unit_id;

CREATE INDEX ix_fw_plugin_payment_account_channel
    ON fw_plugin_payment_account (channel, status);

ALTER TABLE fw_plugin_payment_account_use
    RENAME COLUMN store_unit_id TO scope_ref;

ALTER INDEX IF EXISTS ix_fw_plugin_payment_account_use_store
    RENAME TO ix_fw_plugin_payment_account_use_scope;
