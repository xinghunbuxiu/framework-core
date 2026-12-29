-- Distinguishes the platform-only schema from the preserved historical upgrade chain.
CREATE TABLE fw_core_schema_lineage (
    lineage VARCHAR(16) PRIMARY KEY CHECK (lineage IN ('core', 'legacy'))
);
INSERT INTO fw_core_schema_lineage(lineage) VALUES ('legacy');
