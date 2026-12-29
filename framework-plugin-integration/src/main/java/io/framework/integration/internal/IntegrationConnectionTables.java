package io.framework.integration.internal;

import java.time.OffsetDateTime;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Table;
import org.jooq.impl.DSL;

/** Typed table/column declarations owned solely by the Integration plugin. */
final class IntegrationConnectionTables {

    private IntegrationConnectionTables() {}

    static final Table<?> CONNECTION = DSL.table(DSL.name("fw_plugin_integration_connection"));

    static final Field<String> C_CONNECTION_ID = DSL.field(DSL.name("connection_id"), String.class);

    static final Field<String> C_CONNECTOR_ID = DSL.field(DSL.name("connector_id"), String.class);

    static final Field<String> C_DISPLAY_NAME = DSL.field(DSL.name("display_name"), String.class);

    static final Field<String> C_SECRET_REF = DSL.field(DSL.name("secret_ref"), String.class);

    static final Field<String> C_OWNER_APP_CODE =
            DSL.field(DSL.name("owner_app_code"), String.class);

    static final Field<String> C_STATUS = DSL.field(DSL.name("status"), String.class);

    static final Field<Long> C_REVISION = DSL.field(DSL.name("revision"), Long.class);

    static final Field<OffsetDateTime> C_CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);

    static final Field<OffsetDateTime> C_UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    static final Table<?> WEBHOOK = DSL.table(DSL.name("fw_plugin_integration_webhook_event"));

    static final Field<String> WEBHOOK_EVENT_ID = DSL.field(DSL.name("event_id"), String.class);

    static final Field<String> WEBHOOK_CONNECTION_ID =
            DSL.field(DSL.name("connection_id"), String.class);

    /** ADR-0164：JOOQ 生成列同步前用 DSL 字段读写。 */
    static final Field<String> WEBHOOK_OWNER = DSL.field(DSL.name("owner_app_code"), String.class);

    static final Field<JSONB> WEBHOOK_PAYLOAD = DSL.field(DSL.name("payload_json"), JSONB.class);

    static final Field<String> WEBHOOK_STATUS = DSL.field(DSL.name("status"), String.class);

    static final Field<Long> WEBHOOK_REVISION = DSL.field(DSL.name("revision"), Long.class);

    static final Field<OffsetDateTime> WEBHOOK_CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);

    static final Field<OffsetDateTime> WEBHOOK_UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    static final Table<?> SYNC = DSL.table(DSL.name("fw_plugin_integration_sync_job"));

    static final Field<String> SYNC_JOB_ID = DSL.field(DSL.name("job_id"), String.class);

    static final Field<String> SYNC_CONNECTION_ID =
            DSL.field(DSL.name("connection_id"), String.class);

    static final Field<String> SYNC_OWNER = DSL.field(DSL.name("owner_app_code"), String.class);

    static final Field<String> SYNC_DIRECTION = DSL.field(DSL.name("direction"), String.class);

    static final Field<String> SYNC_RESOURCE_TYPE =
            DSL.field(DSL.name("resource_type"), String.class);

    static final Field<JSONB> SYNC_REQUEST = DSL.field(DSL.name("request_json"), JSONB.class);

    static final Field<String> SYNC_STATUS = DSL.field(DSL.name("status"), String.class);

    static final Field<Integer> SYNC_HTTP_STATUS =
            DSL.field(DSL.name("http_status"), Integer.class);

    static final Field<JSONB> SYNC_RESPONSE = DSL.field(DSL.name("response_json"), JSONB.class);

    static final Field<Long> SYNC_REVISION = DSL.field(DSL.name("revision"), Long.class);

    static final Field<OffsetDateTime> SYNC_CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);

    static final Field<OffsetDateTime> SYNC_UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    static final Table<?> SYNC_RESOURCE =
            DSL.table(DSL.name("fw_plugin_integration_sync_resource"));

    static final Field<String> SYNC_RESOURCE_CONNECTION_ID =
            DSL.field(DSL.name("connection_id"), String.class);

    static final Field<String> SYNC_RESOURCE_OWNER =
            DSL.field(DSL.name("owner_app_code"), String.class);

    static final Field<String> SYNC_RESOURCE_TYPE_COL =
            DSL.field(DSL.name("resource_type"), String.class);

    static final Field<String> SYNC_RESOURCE_METHOD =
            DSL.field(DSL.name("http_method"), String.class);

    static final Field<String> SYNC_RESOURCE_PATH = DSL.field(DSL.name("path"), String.class);

    static final Field<JSONB> SYNC_RESOURCE_HEADERS =
            DSL.field(DSL.name("headers_json"), JSONB.class);

    static final Field<JSONB> SYNC_RESOURCE_QUERY = DSL.field(DSL.name("query_json"), JSONB.class);

    static final Field<Long> SYNC_RESOURCE_REVISION = DSL.field(DSL.name("revision"), Long.class);

    static final Field<OffsetDateTime> SYNC_RESOURCE_CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);

    static final Field<OffsetDateTime> SYNC_RESOURCE_UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    static final Table<?> SYNC_MAPPING = DSL.table(DSL.name("fw_plugin_integration_sync_mapping"));

    static final Field<String> SYNC_MAPPING_CONNECTION_ID =
            DSL.field(DSL.name("connection_id"), String.class);

    static final Field<String> SYNC_MAPPING_OWNER =
            DSL.field(DSL.name("owner_app_code"), String.class);

    static final Field<String> SYNC_MAPPING_RESOURCE_TYPE =
            DSL.field(DSL.name("resource_type"), String.class);

    static final Field<JSONB> SYNC_MAPPING_SPEC = DSL.field(DSL.name("spec_json"), JSONB.class);

    static final Field<Long> SYNC_MAPPING_REVISION = DSL.field(DSL.name("revision"), Long.class);

    static final Field<OffsetDateTime> SYNC_MAPPING_CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);

    static final Field<OffsetDateTime> SYNC_MAPPING_UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    /** ADR-0160：非密连接参数；JOOQ 生成列同步前用 DSL 字段读写。 */
    static final Field<JSONB> CONNECTION_CONFIG_JSON =
            DSL.field(DSL.name("config_json"), JSONB.class);
}
