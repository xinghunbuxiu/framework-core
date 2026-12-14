package io.framework.core.node;

import org.jooq.Field;
import org.jooq.JSONB;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;

/**
 * Dynamic SQL expressions used by Node persistence queries.
 *
 * <p>Static database tables and columns must come from jOOQ Codegen. This class
 * is limited to expressions whose SQL structure depends on runtime arguments.</p>
 */
public final class NodeSqlExpressions {
    private NodeSqlExpressions() {}

    /** Extracts a JSONB attribute as text using a runtime-selected key. */
    public static Field<String> attrText(Field<JSONB> attributes, String key) {
        return field("{0}->>{1}", String.class, attributes, inline(key));
    }
}
