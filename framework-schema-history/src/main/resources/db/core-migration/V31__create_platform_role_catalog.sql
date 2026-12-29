CREATE TABLE fw_platform_role_catalog_entry (
    role_key VARCHAR(80) PRIMARY KEY,
    role_node_id UUID NOT NULL UNIQUE,
    catalog_version INTEGER NOT NULL,
    CONSTRAINT fk_fw_platform_role_catalog_node
        FOREIGN KEY (role_node_id) REFERENCES fw_node(id) ON DELETE RESTRICT,
    CONSTRAINT ck_fw_platform_role_catalog_key
        CHECK (role_key ~ '^[a-z][a-z0-9-]{1,79}$'),
    CONSTRAINT ck_fw_platform_role_catalog_version
        CHECK (catalog_version > 0)
);
