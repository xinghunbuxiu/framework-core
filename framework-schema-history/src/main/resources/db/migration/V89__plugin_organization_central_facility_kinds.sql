-- Organization CENTRAL_WAREHOUSE / CENTRAL_KITCHEN unit kinds (ADR-0073).

ALTER TABLE fw_plugin_organization_unit
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_organization_unit_kind;

ALTER TABLE fw_plugin_organization_unit
    ADD CONSTRAINT ck_fw_plugin_organization_unit_kind
    CHECK (unit_kind IN (
        'MERCHANT',
        'ORGANIZATION',
        'STORE',
        'CENTRAL_WAREHOUSE',
        'CENTRAL_KITCHEN'
    ));
