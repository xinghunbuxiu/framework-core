-- ADR-0162: objectId is unique per owning App, not globally.
-- owner_app_code is already NOT NULL (V61).

ALTER TABLE fw_plugin_storage_object
    DROP CONSTRAINT pk_fw_plugin_storage_object;

ALTER TABLE fw_plugin_storage_object
    ADD CONSTRAINT pk_fw_plugin_storage_object
        PRIMARY KEY (owner_app_code, object_id);
