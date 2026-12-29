-- ADR-0165: payment accountId / orderId / refundId unique per App.

-- ---------------------------------------------------------------------------
-- ACCOUNT
-- ---------------------------------------------------------------------------
UPDATE fw_plugin_payment_account
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_payment_account
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_payment_order
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_payment_order_account;

ALTER TABLE fw_plugin_payment_account
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_payment_account;

ALTER TABLE fw_plugin_payment_account
    ADD CONSTRAINT pk_fw_plugin_payment_account
        PRIMARY KEY (owner_app_code, account_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_payment_account_id
    ON fw_plugin_payment_account (account_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_payment_account_owner_active
    ON fw_plugin_payment_account (owner_app_code, status);

-- ---------------------------------------------------------------------------
-- ORDER
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_payment_refund
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_payment_refund_order;

ALTER TABLE fw_plugin_payment_order
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_payment_order o
SET owner_app_code = a.owner_app_code
FROM fw_plugin_payment_account a
WHERE o.account_id = a.account_id
  AND (o.owner_app_code IS NULL OR btrim(o.owner_app_code) = '');

UPDATE fw_plugin_payment_order
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_payment_order
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_payment_order
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_payment_order;

ALTER TABLE fw_plugin_payment_order
    ADD CONSTRAINT pk_fw_plugin_payment_order
        PRIMARY KEY (owner_app_code, order_id);

ALTER TABLE fw_plugin_payment_order
    ADD CONSTRAINT fk_fw_plugin_payment_order_account
        FOREIGN KEY (owner_app_code, account_id)
        REFERENCES fw_plugin_payment_account (owner_app_code, account_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_payment_order_owner_accepted
    ON fw_plugin_payment_order (owner_app_code, status, created_at)
    WHERE status = 'ACCEPTED';

-- ---------------------------------------------------------------------------
-- REFUND
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_payment_refund
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_payment_refund r
SET owner_app_code = o.owner_app_code
FROM fw_plugin_payment_order o
WHERE r.order_id = o.order_id
  AND (r.owner_app_code IS NULL OR btrim(r.owner_app_code) = '');

UPDATE fw_plugin_payment_refund
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_payment_refund
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_payment_refund
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_payment_refund;

ALTER TABLE fw_plugin_payment_refund
    ADD CONSTRAINT pk_fw_plugin_payment_refund
        PRIMARY KEY (owner_app_code, refund_id);

ALTER TABLE fw_plugin_payment_refund
    ADD CONSTRAINT fk_fw_plugin_payment_refund_order
        FOREIGN KEY (owner_app_code, order_id)
        REFERENCES fw_plugin_payment_order (owner_app_code, order_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_payment_refund_owner_accepted
    ON fw_plugin_payment_refund (owner_app_code, status, created_at)
    WHERE status = 'ACCEPTED';

-- ---------------------------------------------------------------------------
-- ACCOUNT USE (scope binding) — stamp owner for FK to composite account PK
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_payment_account_use
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_payment_account_use u
SET owner_app_code = a.owner_app_code
FROM fw_plugin_payment_account a
WHERE u.account_id = a.account_id
  AND (u.owner_app_code IS NULL OR btrim(u.owner_app_code) = '');

UPDATE fw_plugin_payment_account_use
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_payment_account_use
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_payment_account_use
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_payment_account_use;

-- V60 renamed store_unit_id → scope_ref. No historical FK to account; keep soft binding.
ALTER TABLE fw_plugin_payment_account_use
    ADD CONSTRAINT pk_fw_plugin_payment_account_use
        PRIMARY KEY (owner_app_code, scope_ref, account_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_payment_account_use_owner_scope
    ON fw_plugin_payment_account_use (owner_app_code, scope_ref, status);
