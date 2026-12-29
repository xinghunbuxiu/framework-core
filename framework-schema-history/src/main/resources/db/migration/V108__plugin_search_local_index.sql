-- Search local document index + query result payload (ADR-0134).
-- Replaces ACCEPTED→COMPLETED noop with real substring hits against stored docs.

ALTER TABLE fw_plugin_search_query
    ADD COLUMN IF NOT EXISTS result_json JSONB,
    ADD COLUMN IF NOT EXISTS last_error VARCHAR(1000);

CREATE TABLE fw_plugin_search_document (
    index_id VARCHAR(128) NOT NULL,
    document_id VARCHAR(128) NOT NULL,
    body_json JSONB NOT NULL,
    revision BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_search_document PRIMARY KEY (index_id, document_id),
    CONSTRAINT fk_fw_plugin_search_document_index
        FOREIGN KEY (index_id) REFERENCES fw_plugin_search_index (index_id),
    CONSTRAINT ck_fw_plugin_search_document_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_search_document_index_updated
    ON fw_plugin_search_document (index_id, updated_at DESC);
