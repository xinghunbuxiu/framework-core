package io.framework.core.auth.authorization;

import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.FwAppActionRequestReview;
import io.framework.core.jooq.tables.FwNode;
import io.framework.core.jooq.tables.FwNodeRelation;
import io.framework.core.jooq.tables.FwNodeType;
import org.jooq.Field;
import org.jooq.JSONB;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;

/**
 * Domain aliases over jOOQ-generated tables for Framework authorization persistence.
 * Schema source of truth: {@code ./scripts/jooq-codegen.sh} → {@code io.framework.core.jooq}.
 */
public final class AuthorizationAuthTables {
    private AuthorizationAuthTables() {}

    public static final FwAppActionRequestReview REVIEW = Tables.FW_APP_ACTION_REQUEST_REVIEW;
    public static final FwNode NODE = Tables.FW_NODE;
    public static final FwNodeType NODE_TYPE = Tables.FW_NODE_TYPE;
    public static final FwNodeRelation RELATION = Tables.FW_NODE_RELATION;

    public static final Field<UUID> REVIEW_REQUEST_RELATION_ID = REVIEW.REQUEST_RELATION_ID;
    public static final Field<String> REVIEW_DECISION = REVIEW.DECISION;
    public static final Field<UUID> REVIEW_REVIEWED_BY_HUMAN_NODE_ID = REVIEW.REVIEWED_BY_HUMAN_NODE_ID;
    public static final Field<String> REVIEW_DECISION_REASON = REVIEW.DECISION_REASON;
    public static final Field<UUID> REVIEW_GRANT_RELATION_ID = REVIEW.GRANT_RELATION_ID;
    public static final Field<OffsetDateTime> REVIEW_REVIEWED_AT = REVIEW.REVIEWED_AT;

    public static final Field<UUID> NODE_ID = NODE.ID;
    public static final Field<UUID> NODE_TYPE_ID = NODE.TYPE_ID;
    public static final Field<String> NODE_STATUS = NODE.STATUS;
    public static final Field<Long> NODE_REVISION = NODE.REVISION;
    public static final Field<UUID> NODE_OWNER_NODE_ID = NODE.OWNER_NODE_ID;
    public static final Field<UUID> NODE_PARENT_NODE_ID = NODE.PARENT_NODE_ID;

    public static final Field<UUID> NODE_TYPE_PK = NODE_TYPE.ID;
    public static final Field<String> NODE_TYPE_NAMESPACE = NODE_TYPE.NAMESPACE;
    public static final Field<String> NODE_TYPE_CODE = NODE_TYPE.CODE;
    public static final Field<String> NODE_TYPE_STATUS = NODE_TYPE.STATUS;

    public static final Field<UUID> RELATION_ID = RELATION.ID;
    public static final Field<UUID> RELATION_SOURCE_NODE_ID = RELATION.SOURCE_NODE_ID;
    public static final Field<UUID> RELATION_SOURCE_NODE_TYPE_ID = RELATION.SOURCE_NODE_TYPE_ID;
    public static final Field<String> RELATION_TYPE = RELATION.RELATION_TYPE;
    public static final Field<UUID> RELATION_TARGET_NODE_ID = RELATION.TARGET_NODE_ID;
    public static final Field<UUID> RELATION_DECLARED_BY_NODE_ID = RELATION.DECLARED_BY_NODE_ID;
    public static final Field<String> RELATION_STATUS = RELATION.STATUS;
    public static final Field<JSONB> RELATION_ATTRIBUTES = RELATION.ATTRIBUTES;
    public static final Field<OffsetDateTime> RELATION_VALID_FROM = RELATION.VALID_FROM;
    public static final Field<OffsetDateTime> RELATION_VALID_UNTIL = RELATION.VALID_UNTIL;

    /** {@code jsonb->>'key'} text extraction against an attributes column. */
    public static Field<String> attrText(Field<JSONB> attributes, String key) {
        return field("{0}->>{1}", String.class, attributes, inline(key));
    }

    /** {@code uuid::text} cast used when matching relation ids stored in JSON attributes. */
    public static Field<String> uuidText(Field<UUID> id) {
        return field("{0}::text", String.class, id);
    }
}
