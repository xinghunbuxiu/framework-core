-- Plugin-owned CONNECTION catalog for io.framework.integration (ADR-0029).
-- New minimal shape — not a port of monolith integration_connection schemas.

CREATE TABLE fw_plugin_integration_connection (
    connection_id VARCHAR(128) NOT NULL,
    connector_id VARCHAR(128) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    secret_ref VARCHAR(200) NOT NULL,
    owner_app_code VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_integration_connection PRIMARY KEY (connection_id),
    CONSTRAINT ck_fw_plugin_integration_connection_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_integration_connection_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_integration_connection_owner
    ON fw_plugin_integration_connection (owner_app_code, status);

CREATE INDEX ix_fw_plugin_integration_connection_connector
    ON fw_plugin_integration_connection (connector_id, status);
