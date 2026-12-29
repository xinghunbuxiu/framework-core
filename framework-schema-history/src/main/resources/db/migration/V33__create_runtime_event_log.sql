CREATE TABLE fw_runtime_event (
    id UUID PRIMARY KEY,
    occurred_at TIMESTAMPTZ NOT NULL,
    event_type VARCHAR(100) NOT NULL,
    severity VARCHAR(10) NOT NULL,
    correlation_id UUID NOT NULL,
    parent_correlation_id UUID,
    component VARCHAR(100) NOT NULL,
    operation VARCHAR(150) NOT NULL,
    outcome VARCHAR(16) NOT NULL,
    reason_code VARCHAR(100),
    http_status SMALLINT,
    duration_ms BIGINT,
    human_node_id UUID REFERENCES fw_node(id) ON DELETE SET NULL,
    app_node_id UUID REFERENCES fw_node(id) ON DELETE SET NULL,
    service_identity_node_id UUID REFERENCES fw_node(id) ON DELETE SET NULL,
    diagnostic_message VARCHAR(1000),
    CONSTRAINT ck_fw_runtime_event_severity
        CHECK (severity IN ('TRACE', 'DEBUG', 'INFO', 'WARN', 'ERROR')),
    CONSTRAINT ck_fw_runtime_event_outcome
        CHECK (outcome IN ('STARTED', 'SUCCEEDED', 'REJECTED', 'FAILED', 'OBSERVED')),
    CONSTRAINT ck_fw_runtime_event_http_status
        CHECK (http_status IS NULL OR http_status BETWEEN 100 AND 599),
    CONSTRAINT ck_fw_runtime_event_duration
        CHECK (duration_ms IS NULL OR duration_ms >= 0)
);

CREATE INDEX idx_fw_runtime_event_correlation
    ON fw_runtime_event (correlation_id, occurred_at, id);

CREATE INDEX idx_fw_runtime_event_type_time
    ON fw_runtime_event (event_type, occurred_at DESC, id);

CREATE INDEX idx_fw_runtime_event_human_time
    ON fw_runtime_event (human_node_id, occurred_at DESC, id)
    WHERE human_node_id IS NOT NULL;

CREATE INDEX idx_fw_runtime_event_app_time
    ON fw_runtime_event (app_node_id, occurred_at DESC, id)
    WHERE app_node_id IS NOT NULL;
