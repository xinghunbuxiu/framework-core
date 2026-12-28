CREATE TABLE fw_auth_human_login_captcha (
    id UUID PRIMARY KEY,
    answer_hash CHAR(64) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_human_login_captcha_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_fw_auth_human_login_captcha_answer_hash CHECK (answer_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX ix_fw_auth_human_login_captcha_expiry
    ON fw_auth_human_login_captcha(expires_at, consumed_at);
