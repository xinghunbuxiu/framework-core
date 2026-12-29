package io.framework.device.internal;

import org.jooq.Field;
import org.jooq.Table;
import org.jooq.impl.DSL;

/** Shared typed device identity columns used by directory and command-ledger owner checks. */
final class DeviceTables {
    static final Table<?> DEVICE = DSL.table(DSL.name("fw_plugin_device"));
    static final Field<String> DEVICE_ID_COL = DSL.field(DSL.name("device_id"), String.class);
    static final Field<String> OWNER_APP_CODE = DSL.field(DSL.name("owner_app_code"), String.class);
    static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);

    private DeviceTables() {}
}
