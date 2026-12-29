ALTER TABLE fw_plugin_installation
    DROP CONSTRAINT ck_fw_plugin_installation_status;

ALTER TABLE fw_plugin_installation
    ADD CONSTRAINT ck_fw_plugin_installation_status
    CHECK (status IN (
        'STAGED','PROVISIONED','STARTED','ACTIVE','DISABLING',
        'DISABLED','UNINSTALLING','FAILED'
    ));
