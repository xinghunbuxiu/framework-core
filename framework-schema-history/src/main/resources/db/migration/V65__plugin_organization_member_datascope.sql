-- Organization members + DataScope (ADR-0044). Opaque human_ref; no Auth table FK.

CREATE TABLE fw_plugin_organization_member (
    member_id VARCHAR(128) NOT NULL,
    human_ref VARCHAR(200) NOT NULL,
    unit_id VARCHAR(128) NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_organization_member PRIMARY KEY (member_id),
    CONSTRAINT fk_fw_plugin_organization_member_unit
        FOREIGN KEY (unit_id) REFERENCES fw_plugin_organization_unit (unit_id),
    CONSTRAINT ck_fw_plugin_organization_member_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_organization_member_revision CHECK (revision > 0)
);

CREATE UNIQUE INDEX ux_fw_plugin_organization_member_active_pair
    ON fw_plugin_organization_member (human_ref, unit_id)
    WHERE status = 'ACTIVE';

CREATE INDEX ix_fw_plugin_organization_member_human
    ON fw_plugin_organization_member (human_ref, status);

CREATE TABLE fw_plugin_organization_data_scope (
    scope_id VARCHAR(128) NOT NULL,
    member_id VARCHAR(128) NOT NULL,
    scope_kind VARCHAR(32) NOT NULL,
    unit_ids_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_organization_data_scope PRIMARY KEY (scope_id),
    CONSTRAINT fk_fw_plugin_organization_data_scope_member
        FOREIGN KEY (member_id) REFERENCES fw_plugin_organization_member (member_id),
    CONSTRAINT ck_fw_plugin_organization_data_scope_kind
        CHECK (scope_kind IN ('SELF_UNIT', 'UNIT_SUBTREE', 'UNIT_LIST')),
    CONSTRAINT ck_fw_plugin_organization_data_scope_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_organization_data_scope_revision CHECK (revision > 0)
);

CREATE UNIQUE INDEX ux_fw_plugin_organization_data_scope_active_member
    ON fw_plugin_organization_data_scope (member_id)
    WHERE status = 'ACTIVE';
