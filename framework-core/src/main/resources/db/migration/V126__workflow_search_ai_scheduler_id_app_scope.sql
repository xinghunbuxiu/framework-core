-- ADR-0167: Workflow / Search / AI / Scheduler IDs unique per owning App.

-- ---------------------------------------------------------------------------
-- WORKFLOW DEFINITION
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_workflow_instance
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_workflow_instance_definition;

ALTER TABLE fw_plugin_workflow_definition
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_workflow_definition
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_workflow_definition
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_workflow_definition
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_workflow_definition;

ALTER TABLE fw_plugin_workflow_definition
    ADD CONSTRAINT pk_fw_plugin_workflow_definition
        PRIMARY KEY (owner_app_code, definition_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_workflow_definition_id
    ON fw_plugin_workflow_definition (definition_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_workflow_definition_owner_active
    ON fw_plugin_workflow_definition (owner_app_code, status);

-- ---------------------------------------------------------------------------
-- WORKFLOW INSTANCE
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_workflow_step
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_workflow_step_instance;
ALTER TABLE fw_plugin_workflow_task
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_workflow_task_instance;

ALTER TABLE fw_plugin_workflow_instance
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_workflow_instance i
SET owner_app_code = d.owner_app_code
FROM fw_plugin_workflow_definition d
WHERE i.definition_id = d.definition_id
  AND (i.owner_app_code IS NULL OR btrim(i.owner_app_code) = '');

UPDATE fw_plugin_workflow_instance
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_workflow_instance
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_workflow_instance
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_workflow_instance;

ALTER TABLE fw_plugin_workflow_instance
    ADD CONSTRAINT pk_fw_plugin_workflow_instance
        PRIMARY KEY (owner_app_code, instance_id);

ALTER TABLE fw_plugin_workflow_instance
    ADD CONSTRAINT fk_fw_plugin_workflow_instance_definition
        FOREIGN KEY (owner_app_code, definition_id)
        REFERENCES fw_plugin_workflow_definition (owner_app_code, definition_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_workflow_instance_owner_accepted
    ON fw_plugin_workflow_instance (owner_app_code, status, created_at)
    WHERE status = 'ACCEPTED';

-- ---------------------------------------------------------------------------
-- WORKFLOW STEP / TASK
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_workflow_step
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_workflow_step s
SET owner_app_code = i.owner_app_code
FROM fw_plugin_workflow_instance i
WHERE s.instance_id = i.instance_id
  AND (s.owner_app_code IS NULL OR btrim(s.owner_app_code) = '');

UPDATE fw_plugin_workflow_step
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_workflow_step
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_workflow_step
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_workflow_step;

ALTER TABLE fw_plugin_workflow_step
    ADD CONSTRAINT pk_fw_plugin_workflow_step
        PRIMARY KEY (owner_app_code, step_id);

ALTER TABLE fw_plugin_workflow_step
    ADD CONSTRAINT fk_fw_plugin_workflow_step_instance
        FOREIGN KEY (owner_app_code, instance_id)
        REFERENCES fw_plugin_workflow_instance (owner_app_code, instance_id);

ALTER TABLE fw_plugin_workflow_task
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_workflow_task t
SET owner_app_code = i.owner_app_code
FROM fw_plugin_workflow_instance i
WHERE t.instance_id = i.instance_id
  AND (t.owner_app_code IS NULL OR btrim(t.owner_app_code) = '');

UPDATE fw_plugin_workflow_task
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_workflow_task
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_workflow_task
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_workflow_task;

ALTER TABLE fw_plugin_workflow_task
    ADD CONSTRAINT pk_fw_plugin_workflow_task
        PRIMARY KEY (owner_app_code, task_id);

ALTER TABLE fw_plugin_workflow_task
    ADD CONSTRAINT fk_fw_plugin_workflow_task_instance
        FOREIGN KEY (owner_app_code, instance_id)
        REFERENCES fw_plugin_workflow_instance (owner_app_code, instance_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_workflow_task_owner_open
    ON fw_plugin_workflow_task (owner_app_code, status, created_at)
    WHERE status = 'OPEN';

-- ---------------------------------------------------------------------------
-- SEARCH INDEX
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_search_query
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_search_query_index;
ALTER TABLE fw_plugin_search_document
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_search_document_index;

ALTER TABLE fw_plugin_search_index
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_search_index
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_search_index
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_search_index
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_search_index;

ALTER TABLE fw_plugin_search_index
    ADD CONSTRAINT pk_fw_plugin_search_index
        PRIMARY KEY (owner_app_code, index_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_search_index_id
    ON fw_plugin_search_index (index_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_search_index_owner_active
    ON fw_plugin_search_index (owner_app_code, status);

-- ---------------------------------------------------------------------------
-- SEARCH DOCUMENT
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_search_document
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_search_document d
SET owner_app_code = i.owner_app_code
FROM fw_plugin_search_index i
WHERE d.index_id = i.index_id
  AND (d.owner_app_code IS NULL OR btrim(d.owner_app_code) = '');

UPDATE fw_plugin_search_document
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_search_document
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_search_document
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_search_document;

ALTER TABLE fw_plugin_search_document
    ADD CONSTRAINT pk_fw_plugin_search_document
        PRIMARY KEY (owner_app_code, index_id, document_id);

ALTER TABLE fw_plugin_search_document
    ADD CONSTRAINT fk_fw_plugin_search_document_index
        FOREIGN KEY (owner_app_code, index_id)
        REFERENCES fw_plugin_search_index (owner_app_code, index_id);

-- ---------------------------------------------------------------------------
-- SEARCH QUERY
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_search_query
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_search_query q
SET owner_app_code = i.owner_app_code
FROM fw_plugin_search_index i
WHERE q.index_id = i.index_id
  AND (q.owner_app_code IS NULL OR btrim(q.owner_app_code) = '');

UPDATE fw_plugin_search_query
SET owner_app_code = COALESCE(
    NULLIF(btrim(query_json ->> 'ownerAppCode'), ''),
    'legacy.unscoped')
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_search_query
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_search_query
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_search_query;

ALTER TABLE fw_plugin_search_query
    ADD CONSTRAINT pk_fw_plugin_search_query
        PRIMARY KEY (owner_app_code, query_id);

ALTER TABLE fw_plugin_search_query
    ADD CONSTRAINT fk_fw_plugin_search_query_index
        FOREIGN KEY (owner_app_code, index_id)
        REFERENCES fw_plugin_search_index (owner_app_code, index_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_search_query_owner_accepted
    ON fw_plugin_search_query (owner_app_code, status, created_at)
    WHERE status = 'ACCEPTED';

-- ---------------------------------------------------------------------------
-- AI MODEL
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_ai_invocation
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_ai_invocation_model;

ALTER TABLE fw_plugin_ai_model
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_ai_model
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_ai_model
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_ai_model
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_ai_model;

ALTER TABLE fw_plugin_ai_model
    ADD CONSTRAINT pk_fw_plugin_ai_model
        PRIMARY KEY (owner_app_code, model_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_ai_model_id
    ON fw_plugin_ai_model (model_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_ai_model_owner_active
    ON fw_plugin_ai_model (owner_app_code, status);

-- ---------------------------------------------------------------------------
-- AI INVOCATION
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_ai_invocation
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_ai_invocation inv
SET owner_app_code = m.owner_app_code
FROM fw_plugin_ai_model m
WHERE inv.model_id = m.model_id
  AND (inv.owner_app_code IS NULL OR btrim(inv.owner_app_code) = '');

UPDATE fw_plugin_ai_invocation
SET owner_app_code = COALESCE(
    NULLIF(btrim(input_json ->> 'ownerAppCode'), ''),
    'legacy.unscoped')
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_ai_invocation
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_ai_invocation
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_ai_invocation;

ALTER TABLE fw_plugin_ai_invocation
    ADD CONSTRAINT pk_fw_plugin_ai_invocation
        PRIMARY KEY (owner_app_code, invocation_id);

ALTER TABLE fw_plugin_ai_invocation
    ADD CONSTRAINT fk_fw_plugin_ai_invocation_model
        FOREIGN KEY (owner_app_code, model_id)
        REFERENCES fw_plugin_ai_model (owner_app_code, model_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_ai_invocation_owner_accepted
    ON fw_plugin_ai_invocation (owner_app_code, status, created_at)
    WHERE status = 'ACCEPTED';

-- ---------------------------------------------------------------------------
-- SCHEDULER JOB
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_scheduler_run
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_scheduler_run_job;

ALTER TABLE fw_plugin_scheduler_job
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_scheduler_job
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_scheduler_job
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_scheduler_job
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_scheduler_job;

ALTER TABLE fw_plugin_scheduler_job
    ADD CONSTRAINT pk_fw_plugin_scheduler_job
        PRIMARY KEY (owner_app_code, job_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_scheduler_job_id
    ON fw_plugin_scheduler_job (job_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_scheduler_job_owner_active
    ON fw_plugin_scheduler_job (owner_app_code, status);

-- ---------------------------------------------------------------------------
-- SCHEDULER RUN
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_scheduler_run
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_scheduler_run r
SET owner_app_code = j.owner_app_code
FROM fw_plugin_scheduler_job j
WHERE r.job_id = j.job_id
  AND (r.owner_app_code IS NULL OR btrim(r.owner_app_code) = '');

UPDATE fw_plugin_scheduler_run
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_scheduler_run
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_scheduler_run
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_scheduler_run;

ALTER TABLE fw_plugin_scheduler_run
    ADD CONSTRAINT pk_fw_plugin_scheduler_run
        PRIMARY KEY (owner_app_code, run_id);

ALTER TABLE fw_plugin_scheduler_run
    ADD CONSTRAINT fk_fw_plugin_scheduler_run_job
        FOREIGN KEY (owner_app_code, job_id)
        REFERENCES fw_plugin_scheduler_job (owner_app_code, job_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_scheduler_run_owner_job_started
    ON fw_plugin_scheduler_run (owner_app_code, job_id, started_at DESC);
