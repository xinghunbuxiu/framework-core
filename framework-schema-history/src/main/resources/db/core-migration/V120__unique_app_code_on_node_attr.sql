-- ADR-0161 follow-up: attributes.appCode must be unique across Nodes (fail closed on collision).

DO $$
DECLARE
    dup TEXT;
BEGIN
    SELECT attributes->>'appCode' INTO dup
    FROM fw_node_attr
    WHERE attributes ? 'appCode'
      AND NULLIF(btrim(attributes->>'appCode'), '') IS NOT NULL
    GROUP BY attributes->>'appCode'
    HAVING COUNT(*) > 1
    LIMIT 1;
    IF dup IS NOT NULL THEN
        RAISE EXCEPTION
            'V120 aborted: duplicate attributes.appCode % — resolve before unique index', dup;
    END IF;
END $$;

CREATE UNIQUE INDEX ux_fw_node_attr_app_code
    ON fw_node_attr ((attributes->>'appCode'))
    WHERE attributes ? 'appCode'
      AND NULLIF(btrim(attributes->>'appCode'), '') IS NOT NULL;
