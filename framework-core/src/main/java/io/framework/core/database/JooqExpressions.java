package io.framework.core.database;

import org.jooq.Field;
import org.jooq.JSONB;

import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;

/**
 * Reusable SQL expressions that are not schema metadata.
 * Static tables and columns must always come from jOOQ Codegen.
 */
public final class JooqExpressions {
    private JooqExpressions() {}

    /** Extracts a JSONB attribute as text using a bound JSON key. */
    public static Field<String> attrText(Field<JSONB> attributes, String key) {
        return field("{0}->>{1}", String.class, attributes, inline(key));
    }

    /** Casts a UUID expression to text for comparison with JSON string values. */
    public static Field<String> uuidText(Field<UUID> id) {
        return field("{0}::text", String.class, id);
    }
}
