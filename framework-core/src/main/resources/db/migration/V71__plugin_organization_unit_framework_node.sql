-- Optional Framework Node binding for organization units (ADR-0045).

ALTER TABLE fw_plugin_organization_unit
    ADD COLUMN framework_node_id VARCHAR(64);

CREATE UNIQUE INDEX ux_fw_plugin_organization_unit_framework_node
    ON fw_plugin_organization_unit (framework_node_id)
    WHERE framework_node_id IS NOT NULL;
