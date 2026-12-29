package io.framework.auth.internal.persistence;

import org.jooq.Name;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.TableField;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;
import org.jooq.impl.TableImpl;

import java.util.UUID;

/**
 * Read/lock-only platform projection. It exposes identity state and revisions,
 * preserving atomic credential/identity checks without importing the Core table model.
 */
public final class IdentityStateTable extends TableImpl<Record> {
    private static final long serialVersionUID = 1L;
    public static final IdentityStateTable FW_NODE = new IdentityStateTable(DSL.name("fw_identity_state"), null);
    public final TableField<Record, UUID> ID = createField(DSL.name("id"), SQLDataType.UUID, this);
    public final TableField<Record, UUID> TYPE_ID = createField(DSL.name("type_id"), SQLDataType.UUID, this);
    public final TableField<Record, String> STATUS = createField(DSL.name("status"), SQLDataType.VARCHAR, this);
    public final TableField<Record, Long> REVISION = createField(DSL.name("revision"), SQLDataType.BIGINT, this);

    private IdentityStateTable(Name name, Table<Record> aliased) { super(name, null, aliased); }
    @Override public IdentityStateTable as(String alias) { return new IdentityStateTable(DSL.name(alias), this); }
}
