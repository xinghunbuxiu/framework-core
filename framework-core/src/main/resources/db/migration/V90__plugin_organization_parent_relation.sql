-- Organization parent CONTAINS mirror pointer (ADR-0074).

ALTER TABLE fw_plugin_organization_unit
    ADD COLUMN IF NOT EXISTS parent_relation_id UUID;
