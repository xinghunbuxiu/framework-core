-- Integration Sync resource execution templates (ADR-0118). Catalog only; no remote runner.

CREATE TABLE fw_plugin_integration_sync_resource (
    connection_id VARCHAR(128) NOT NULL,
    resource_type VARCHAR(128) NOT NULL,
    http_method VARCHAR(16) NOT NULL,
    path VARCHAR(512) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_integration_sync_resource
        PRIMARY KEY (connection_id, resource_type),
    CONSTRAINT fk_fw_plugin_integration_sync_resource_connection
        FOREIGN KEY (connection_id) REFERENCES fw_plugin_integration_connection (connection_id),
    CONSTRAINT ck_fw_plugin_integration_sync_resource_method
        CHECK (http_method IN ('GET', 'POST', 'PUT', 'PATCH', 'DELETE')),
    CONSTRAINT ck_fw_plugin_integration_sync_resource_path
        CHECK (path LIKE '/%' AND path NOT LIKE '%://%' AND path NOT LIKE '//%'),
    CONSTRAINT ck_fw_plugin_integration_sync_resource_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_integration_sync_resource_connection
    ON fw_plugin_integration_sync_resource (connection_id, created_at);
