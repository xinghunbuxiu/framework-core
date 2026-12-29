-- Plugin-owned organization directory for io.framework.organization (ADR-0032).
-- New minimal shape — not a port of monolith tenant/merchant/store schemas.

CREATE TABLE fw_plugin_organization_unit (
    unit_id VARCHAR(128) NOT NULL,
    unit_kind VARCHAR(32) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    parent_unit_id VARCHAR(128),
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_organization_unit PRIMARY KEY (unit_id),
    CONSTRAINT ck_fw_plugin_organization_unit_kind
        CHECK (unit_kind IN ('MERCHANT', 'ORGANIZATION', 'STORE')),
    CONSTRAINT ck_fw_plugin_organization_unit_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_organization_unit_revision CHECK (revision > 0),
    CONSTRAINT fk_fw_plugin_organization_unit_parent
        FOREIGN KEY (parent_unit_id) REFERENCES fw_plugin_organization_unit (unit_id)
);

CREATE INDEX ix_fw_plugin_organization_unit_parent
    ON fw_plugin_organization_unit (parent_unit_id, status);

CREATE INDEX ix_fw_plugin_organization_unit_kind
    ON fw_plugin_organization_unit (unit_kind, status);
