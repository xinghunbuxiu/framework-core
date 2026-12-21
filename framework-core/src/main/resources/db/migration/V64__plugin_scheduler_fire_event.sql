-- Optional Scheduler → Event fire fields (ADR-0043). Opaque type id; no FK to event.

ALTER TABLE fw_plugin_scheduler_job
    ADD COLUMN fire_event_type_id VARCHAR(200),
    ADD COLUMN fire_payload_json JSONB;

ALTER TABLE fw_plugin_scheduler_job
    ADD CONSTRAINT ck_fw_plugin_scheduler_job_fire_payload
        CHECK (
            (fire_event_type_id IS NULL AND fire_payload_json IS NULL)
            OR (fire_event_type_id IS NOT NULL AND char_length(trim(fire_event_type_id)) > 0)
        );
