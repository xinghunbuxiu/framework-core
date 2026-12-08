ALTER TABLE fw_node
    ADD COLUMN archived_at TIMESTAMPTZ,
    ADD COLUMN archived_from_status VARCHAR(24);

ALTER TABLE fw_node DROP CONSTRAINT ck_fw_node_status;
ALTER TABLE fw_node
    ADD CONSTRAINT ck_fw_node_status
    CHECK (status IN ('PENDING','ACTIVE','SUSPENDED','DISABLED','ARCHIVED','TOMBSTONED'));

ALTER TABLE fw_node
    ADD CONSTRAINT ck_fw_node_archive_metadata
    CHECK (
        (status = 'ARCHIVED' AND archived_at IS NOT NULL
            AND archived_from_status IN ('PENDING','ACTIVE','SUSPENDED','DISABLED'))
        OR
        (status <> 'ARCHIVED' AND archived_at IS NULL AND archived_from_status IS NULL)
    );
