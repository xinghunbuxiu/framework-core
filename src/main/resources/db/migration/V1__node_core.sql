CREATE TABLE fw_node_type (
    id UUID PRIMARY KEY,
    namespace VARCHAR(160) NOT NULL,
    code VARCHAR(120) NOT NULL,
    name VARCHAR(200) NOT NULL,
    registered_by_node_id UUID NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    schema_version INTEGER NOT NULL DEFAULT 1,
    attributes_schema JSONB NOT NULL DEFAULT '{"type":"object"}'::jsonb,
    relation_rules JSONB NOT NULL DEFAULT '{"outgoing":[]}'::jsonb,
    lifecycle_rules JSONB NOT NULL DEFAULT '{}'::jsonb,
    parent_rules JSONB NOT NULL DEFAULT '{}'::jsonb,
    description TEXT,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_fw_node_type_namespace_code UNIQUE(namespace, code),
    CONSTRAINT ck_fw_node_type_platform_identity CHECK (
        ((namespace = 'SYS' AND code = 'PLATFORM') = (id = '00000000-0000-4000-8000-000000000001'::uuid))
    ),
    CONSTRAINT ck_fw_node_type_namespace CHECK (
        namespace = 'SYS' OR namespace ~ '^APP\\.[a-z0-9][a-z0-9_-]*(\\.[a-z0-9][a-z0-9_-]*)*$'
    ),
    CONSTRAINT ck_fw_node_type_status CHECK(status IN ('ACTIVE','RETIRED')),
    CONSTRAINT ck_fw_node_type_schema_version CHECK(schema_version > 0),
    CONSTRAINT ck_fw_node_type_revision CHECK(revision > 0),
    CONSTRAINT ck_fw_node_type_attributes_schema_object CHECK(jsonb_typeof(attributes_schema) = 'object'),
    CONSTRAINT ck_fw_node_type_relation_rules_object CHECK(jsonb_typeof(relation_rules) = 'object'),
    CONSTRAINT ck_fw_node_type_lifecycle_rules_object CHECK(jsonb_typeof(lifecycle_rules) = 'object'),
    CONSTRAINT ck_fw_node_type_parent_rules_object CHECK(jsonb_typeof(parent_rules) = 'object')
);
CREATE INDEX ix_fw_node_type_registrar_status ON fw_node_type(registered_by_node_id,status);

CREATE TABLE fw_node (
    id UUID PRIMARY KEY,
    type_id UUID NOT NULL,
    name VARCHAR(200) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    owner_node_id UUID NOT NULL,
    parent_node_id UUID,
    description TEXT,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT ck_fw_node_status CHECK(status IN ('PENDING','ACTIVE','SUSPENDED','DISABLED','TOMBSTONED')),
    CONSTRAINT ck_fw_node_revision CHECK(revision > 0),
    CONSTRAINT ck_fw_node_tombstone_timestamp CHECK((status = 'TOMBSTONED') = (deleted_at IS NOT NULL)),
    CONSTRAINT ck_fw_node_platform_root_shape CHECK (
        (type_id = '00000000-0000-4000-8000-000000000001'::uuid AND owner_node_id = id AND parent_node_id IS NULL)
        OR
        (type_id <> '00000000-0000-4000-8000-000000000001'::uuid AND owner_node_id <> id AND parent_node_id IS NOT NULL AND parent_node_id <> id)
    )
);
CREATE UNIQUE INDEX uq_fw_node_single_platform ON fw_node(type_id)
    WHERE type_id = '00000000-0000-4000-8000-000000000001'::uuid;
CREATE INDEX ix_fw_node_owner_status ON fw_node(owner_node_id,status);
CREATE INDEX ix_fw_node_parent_status ON fw_node(parent_node_id,status) WHERE parent_node_id IS NOT NULL;
CREATE INDEX ix_fw_node_type_status ON fw_node(type_id,status);
